#!/usr/bin/env python3
"""Merge a multi-part audiobook folder (.m4a/.mp3/.m4b/etc.) into a single streaming-ready .m4b.

Features:
  - Natural numeric sorting (Part2 before Part10, 001..017).
  - Automatic lossless stream copy (-c:a copy) when all inputs are matching AAC (.m4a/.m4b).
  - Automatic AAC encoding for .mp3/.ogg/.opus/.flac inputs (default 64k or --bitrate).
  - Generates per-part MP4 chapters + book metadata (title/artist/album).
  - Auto-embeds cover art from folder (*cover*.jpg / <book>.jpg / .png) or first audio file.
  - Always writes -movflags +faststart so Audiobook Streamer cold-starts in minimal RTTs.

Examples:
  python tools/merge_to_m4b.py "E:\\Audiobook\\The Safekeep"
  python tools/merge_to_m4b.py "E:\\Audiobook\\Normal People" --bitrate 64k
  python tools/merge_to_m4b.py "E:\\Audiobook\\The Safekeep" --dry-run
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

AUDIO_EXTENSIONS = {".m4a", ".m4b", ".mp4", ".mp3", ".ogg", ".opus", ".flac", ".wav"}
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}


@dataclass
class SubChapter:
    start_ms: int
    title: str


@dataclass
class AudioPart:
    path: Path
    duration_ms: int
    codec_name: str
    sample_rate: int
    channels: int
    bitrate_bps: int
    tag_title: str
    tag_artist: str
    tag_album: str
    has_embedded_art: bool
    sub_chapters: list[SubChapter] = field(default_factory=list)


def natural_sort_key(path: Path) -> list[Any]:
    parts = re.split(r"(\d+)", path.name.lower())
    return [int(p) if p.isdigit() else p for p in parts]


def find_tool(name: str) -> str:
    resolved = shutil.which(name)
    if not resolved:
        raise FileNotFoundError(
            f"'{name}' tidak ditemukan di PATH. Pasang ffmpeg/ffprobe terlebih dahulu."
        )
    return resolved


def parse_overdrive_time_ms(raw_time: str) -> int | None:
    text = raw_time.strip()
    if not text:
        return None
    parts = text.split(":")
    try:
        if len(parts) == 3:
            hours = int(parts[0])
            minutes = int(parts[1])
            seconds = float(parts[2])
        elif len(parts) == 2:
            hours = 0
            minutes = int(parts[0])
            seconds = float(parts[1])
        elif len(parts) == 1:
            hours = 0
            minutes = 0
            seconds = float(parts[0])
        else:
            return None
        return max(0, round(((hours * 3600) + (minutes * 60) + seconds) * 1000))
    except ValueError:
        return None


def parse_overdrive_markers(raw_xml: str, duration_ms: int) -> list[SubChapter]:
    if not raw_xml.strip():
        return []
    try:
        root = ET.fromstring(raw_xml.strip())
    except ET.ParseError:
        return []
    result: list[SubChapter] = []
    for marker in root.findall(".//Marker"):
        name_el = marker.find("Name")
        time_el = marker.find("Time")
        if name_el is None or time_el is None:
            continue
        title = (name_el.text or "").strip()
        start_ms = parse_overdrive_time_ms(time_el.text or "")
        if not title or start_ms is None or start_ms >= duration_ms:
            continue
        result.append(SubChapter(start_ms=start_ms, title=title))
    result.sort(key=lambda c: c.start_ms)
    return result


def probe_part(ffprobe_bin: str, file_path: Path) -> AudioPart:
    cmd = [
        ffprobe_bin,
        "-v",
        "quiet",
        "-print_format",
        "json",
        "-show_chapters",
        "-show_format",
        "-show_streams",
        str(file_path),
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", check=True)
    data = json.loads(res.stdout)

    streams = data.get("streams") or []
    audio_stream = next((s for s in streams if s.get("codec_type") == "audio"), None)
    if audio_stream is None:
        raise ValueError(f"Tidak ada stream audio di: {file_path.name}")

    has_art = any(
        s.get("codec_type") == "video" and (s.get("disposition") or {}).get("attached_pic") == 1
        for s in streams
    )

    fmt = data.get("format") or {}
    duration_sec = float(audio_stream.get("duration") or fmt.get("duration") or 0.0)
    duration_ms = max(1, round(duration_sec * 1000))

    tags: dict[str, str] = {}
    for src in (fmt.get("tags") or {}, audio_stream.get("tags") or {}):
        for k, v in src.items():
            if v is not None and str(v).strip():
                tags[str(k).lower()] = str(v).strip()

    # 1. Prefer native embedded chapters (MP4 chpl/chap or ID3 CHAP) if present inside this part.
    sub_chapters: list[SubChapter] = []
    for idx, ch in enumerate(data.get("chapters") or [], start=1):
        try:
            start_ms = max(0, round(float(ch.get("start_time") or 0.0) * 1000))
        except (TypeError, ValueError):
            continue
        ch_tags = {str(k).lower(): str(v).strip() for k, v in (ch.get("tags") or {}).items() if v}
        ch_title = ch_tags.get("title") or f"Chapter {idx}"
        if start_ms < duration_ms:
            sub_chapters.append(SubChapter(start_ms=start_ms, title=ch_title))

    # 2. Otherwise check OverDrive/Libby MediaMarkers XML tag (common in multi-part MP3 audiobooks).
    if not sub_chapters and "overdrive mediamarkers" in tags:
        sub_chapters = parse_overdrive_markers(tags["overdrive mediamarkers"], duration_ms)

    bitrate_raw = audio_stream.get("bit_rate") or fmt.get("bit_rate") or 0
    return AudioPart(
        path=file_path,
        duration_ms=duration_ms,
        codec_name=str(audio_stream.get("codec_name") or "").lower(),
        sample_rate=int(audio_stream.get("sample_rate") or 0),
        channels=int(audio_stream.get("channels") or 0),
        bitrate_bps=int(bitrate_raw) if str(bitrate_raw).isdigit() else 0,
        tag_title=tags.get("title", ""),
        tag_artist=tags.get("artist") or tags.get("album_artist", ""),
        tag_album=tags.get("album", ""),
        has_embedded_art=has_art,
        sub_chapters=sub_chapters,
    )


def find_folder_cover(folder: Path) -> Path | None:
    search_dirs = [folder]
    metadata_dir = folder / "metadata"
    if metadata_dir.is_dir():
        search_dirs.append(metadata_dir)

    images: list[Path] = []
    for d in search_dirs:
        images.extend(
            sorted(
                (p for p in d.iterdir() if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS),
                key=natural_sort_key,
            )
        )
    if not images:
        return None
    folder_lower = folder.name.lower()
    for priority_check in (
        lambda p: "cover" in p.stem.lower(),
        lambda p: "folder" in p.stem.lower() or "front" in p.stem.lower(),
        lambda p: folder_lower in p.stem.lower(),
    ):
        for img in images:
            if priority_check(img):
                return img
    return images[0]


@dataclass
class ExternalBookMetadata:
    title: str = ""
    artist: str = ""
    chapters_by_spine: dict[int, list[SubChapter]] = field(default_factory=dict)
    source_name: str = ""


def load_external_metadata(folder: Path, parts: list[AudioPart]) -> ExternalBookMetadata | None:
    """Loads Libby/OverDrive metadata.json (from folder/ or folder/metadata/) if present."""
    candidates = [folder / "metadata" / "metadata.json", folder / "metadata.json"]
    meta_path = next((p for p in candidates if p.is_file()), None)
    if meta_path is None:
        return None

    try:
        raw = json.loads(meta_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return None
    if not isinstance(raw, dict):
        return None

    title = str(raw.get("title") or "").strip()

    creators = raw.get("creator")
    authors: list[str] = []
    all_creators: list[str] = []
    if isinstance(creators, list):
        for item in creators:
            if not isinstance(item, dict):
                continue
            name = str(item.get("name") or "").strip()
            role = str(item.get("role") or "").strip().lower()
            if not name:
                continue
            all_creators.append(name)
            if role == "author":
                authors.append(name)
    artist = ", ".join(authors) if authors else (", ".join(all_creators[:1]) if all_creators else "")

    chapters_by_spine: dict[int, list[SubChapter]] = {}
    raw_chapters = raw.get("chapters")
    if isinstance(raw_chapters, list) and parts:
        spine_list = raw.get("spine")
        spine_count_matches = (
            not isinstance(spine_list, list) or len(spine_list) == len(parts)
        )
        if spine_count_matches:
            for ch in raw_chapters:
                if not isinstance(ch, dict):
                    continue
                ch_title = str(ch.get("title") or "").strip()
                spine_idx = ch.get("spine")
                offset_sec = ch.get("offset")
                if not ch_title or not isinstance(spine_idx, int):
                    continue
                if spine_idx < 0 or spine_idx >= len(parts):
                    continue
                try:
                    start_ms = max(0, round(float(offset_sec or 0.0) * 1000))
                except (TypeError, ValueError):
                    continue
                if start_ms >= parts[spine_idx].duration_ms:
                    continue
                chapters_by_spine.setdefault(spine_idx, []).append(
                    SubChapter(start_ms=start_ms, title=ch_title)
                )
            for spine_chapters in chapters_by_spine.values():
                spine_chapters.sort(key=lambda c: c.start_ms)

    rel_source = str(meta_path.relative_to(folder))
    return ExternalBookMetadata(
        title=title,
        artist=artist,
        chapters_by_spine=chapters_by_spine,
        source_name=rel_source,
    )


def derive_chapter_titles(parts: list[AudioPart], book_title: str) -> list[str]:
    tag_titles = [p.tag_title.strip() for p in parts]
    unique_non_empty_tags = {t for t in tag_titles if t and t.lower() != book_title.lower()}
    use_tags = len(unique_non_empty_tags) >= max(2, len(parts) // 2)

    prefix_pattern = re.compile(
        rf"^{re.escape(book_title)}[\s._\-–—:]*",
        flags=re.IGNORECASE,
    )

    titles: list[str] = []
    for idx, part in enumerate(parts, start=1):
        if use_tags and part.tag_title.strip():
            titles.append(part.tag_title.strip())
            continue

        stem = part.path.stem.strip()
        cleaned = prefix_pattern.sub("", stem).strip(" -_.")
        if cleaned.isdigit():
            titles.append(f"Part {int(cleaned)}")
        elif cleaned:
            # Normalize "Part01" -> "Part 01" for nicer display.
            cleaned = re.sub(r"^(part|chapter|ch|disc|cd|track)(\d+)$", r"\1 \2", cleaned, flags=re.IGNORECASE)
            titles.append(cleaned)
        else:
            titles.append(f"Chapter {idx}")
    return titles


def escape_ffmetadata(value: str) -> str:
    return (
        value.replace("\\", "\\\\")
        .replace("=", "\\=")
        .replace(";", "\\;")
        .replace("#", "\\#")
        .replace("\n", " ")
    )


@dataclass
class MergedChapter:
    start_ms: int
    end_ms: int
    title: str


def build_merged_chapters(
    parts: list[AudioPart],
    fallback_part_titles: list[str],
    external_source_label: str | None = None,
) -> tuple[list[MergedChapter], str]:
    """Builds the unified chapter timeline across all merged parts.

    Prefers real internal chapters / OverDrive MediaMarkers when present, merging continuation
    markers (e.g. a chapter split across Part 1 -> Part 2 with the same title at 0:00) cleanly.
    """
    has_any_sub = any(p.sub_chapters for p in parts)
    raw: list[SubChapter] = []
    cursor_ms = 0

    for part, fallback_title in zip(parts, fallback_part_titles):
        if part.sub_chapters:
            for sub in part.sub_chapters:
                abs_start = cursor_ms + sub.start_ms
                # Collapse OverDrive continuation markers when the same chapter resumes at 0:00 of next part.
                if (
                    raw
                    and sub.start_ms <= 1_000
                    and raw[-1].title.strip().lower() == sub.title.strip().lower()
                ):
                    continue
                raw.append(SubChapter(start_ms=abs_start, title=sub.title))
        else:
            raw.append(SubChapter(start_ms=cursor_ms, title=fallback_title))
        cursor_ms += part.duration_ms

    total_ms = cursor_ms
    merged: list[MergedChapter] = []
    for idx, ch in enumerate(raw):
        end_ms = raw[idx + 1].start_ms if idx + 1 < len(raw) else total_ms
        if end_ms <= ch.start_ms:
            continue
        merged.append(MergedChapter(start_ms=ch.start_ms, end_ms=end_ms, title=ch.title))

    if external_source_label:
        source_label = external_source_label
    else:
        source_label = "embedded/OverDrive chapters" if has_any_sub else "1 chapter per file"
    return merged, source_label


def build_ffmetadata(
    chapters: list[MergedChapter],
    book_title: str,
    artist: str,
) -> str:
    lines = [
        ";FFMETADATA1",
        f"title={escape_ffmetadata(book_title)}",
        f"album={escape_ffmetadata(book_title)}",
    ]
    if artist:
        lines.append(f"artist={escape_ffmetadata(artist)}")
        lines.append(f"album_artist={escape_ffmetadata(artist)}")

    for ch in chapters:
        lines.extend(
            [
                "",
                "[CHAPTER]",
                "TIMEBASE=1/1000",
                f"START={ch.start_ms}",
                f"END={ch.end_ms}",
                f"title={escape_ffmetadata(ch.title)}",
            ]
        )
    lines.append("")
    return "\n".join(lines)


def can_lossless_copy(parts: list[AudioPart]) -> bool:
    if not parts:
        return False
    first = parts[0]
    return all(
        p.codec_name == "aac"
        and p.sample_rate == first.sample_rate
        and p.channels == first.channels
        and p.sample_rate > 0
        and p.channels > 0
        for p in parts
    )


def detect_best_aac_encoder(ffmpeg_bin: str) -> str:
    """Prefer Windows Media Foundation hardware-accelerated AAC (aac_mf) when available (~3x faster than native aac)."""
    try:
        res = subprocess.run(
            [ffmpeg_bin, "-hide_banner", "-encoders"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            check=False,
        )
        if re.search(r"\baac_mf\b", res.stdout):
            return "aac_mf"
    except OSError:
        pass
    return "aac"


def encode_part_to_aac(
    ffmpeg_bin: str,
    encoder: str,
    src_path: Path,
    dst_path: Path,
    bitrate: str,
    sample_rate: int,
    channels: int,
) -> Path:
    cmd = [
        ffmpeg_bin,
        "-y",
        "-v",
        "error",
        "-i",
        str(src_path),
        "-vn",
        "-c:a",
        encoder,
        "-b:a",
        bitrate,
    ]
    if sample_rate > 0:
        cmd.extend(["-ar", str(sample_rate)])
    if channels > 0:
        cmd.extend(["-ac", str(channels)])
    cmd.extend(["-f", "mp4", str(dst_path)])
    subprocess.run(cmd, check=True)
    return dst_path


def format_concat_entry(path: Path) -> str:
    escaped = str(path.resolve()).replace("'", "'\\''")
    return f"file '{escaped}'"


def format_duration(total_ms: int) -> str:
    total_sec = total_ms // 1000
    h, rem = divmod(total_sec, 3600)
    m, s = divmod(rem, 60)
    return f"{h:d}:{m:02d}:{s:02d}" if h else f"{m:02d}:{s:02d}"


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Gabungkan folder audiobook multi-file (.m4a/.mp3/dll) menjadi 1 file .m4b ber-chapter + cover + faststart."
    )
    parser.add_argument("folder", type=Path, help="Folder berisi file audio audiobook")
    parser.add_argument(
        "-o",
        "--output",
        type=Path,
        default=None,
        help="Path file .m4b output (default: <parent_folder>/<NamaFolder>.m4b)",
    )
    parser.add_argument(
        "--title",
        default=None,
        help="Judul buku (default: nama folder)",
    )
    parser.add_argument(
        "--artist",
        default=None,
        help="Nama penulis/narator (default: diambil dari tag audio jika ada)",
    )
    parser.add_argument(
        "--cover",
        type=Path,
        default=None,
        help="Path gambar cover manual (default: otomatis cari .jpg/.png di folder atau cover tertanam)",
    )
    parser.add_argument(
        "--bitrate",
        default=None,
        help="Paksa re-encode AAC dengan bitrate tertentu (contoh: 64k, 48k, 96k). Jika tidak diisi, .m4a AAC dicopy lossless dan .mp3 di-encode 64k.",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Tampilkan rencana chapter, cover, dan mode codec tanpa menjalankan ffmpeg.",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    folder: Path = args.folder.resolve()
    if not folder.is_dir():
        print(f"Error: folder tidak ditemukan: {folder}", file=sys.stderr)
        return 1

    audio_files = sorted(
        (p for p in folder.iterdir() if p.is_file() and p.suffix.lower() in AUDIO_EXTENSIONS),
        key=natural_sort_key,
    )
    if not audio_files:
        print(f"Error: tidak ada file audio yang didukung di: {folder}", file=sys.stderr)
        return 1

    ffprobe_bin = find_tool("ffprobe")
    ffmpeg_bin = find_tool("ffmpeg")

    print(f"Memindai {len(audio_files)} file audio di: {folder}")
    parts = [probe_part(ffprobe_bin, f) for f in audio_files]

    ext_meta = load_external_metadata(folder, parts)
    external_chapter_source: str | None = None
    if ext_meta and ext_meta.chapters_by_spine and not any(p.sub_chapters for p in parts):
        for spine_idx, sub_list in ext_meta.chapters_by_spine.items():
            parts[spine_idx].sub_chapters = sub_list
        external_chapter_source = ext_meta.source_name

    book_title = (args.title or (ext_meta.title if ext_meta and ext_meta.title else "") or folder.name).strip()
    artist = (
        args.artist
        or next((p.tag_artist for p in parts if p.tag_artist), "")
        or (ext_meta.artist if ext_meta else "")
    ).strip()

    cover_path: Path | None = args.cover.resolve() if args.cover else find_folder_cover(folder)
    if args.cover and not cover_path.is_file():
        print(f"Error: file cover tidak ditemukan: {cover_path}", file=sys.stderr)
        return 1

    output_m4b: Path = (
        args.output.resolve()
        if args.output
        else folder.parent / f"{book_title}.m4b"
    )
    if output_m4b.suffix.lower() != ".m4b":
        output_m4b = output_m4b.with_suffix(".m4b")

    lossless = args.bitrate is None and can_lossless_copy(parts)
    aac_encoder = "aac" if lossless else detect_best_aac_encoder(ffmpeg_bin)
    if lossless:
        encode_mode = "lossless copy (-c:a copy)"
        target_bitrate = None
    else:
        default_kbps = max(48, min(128, round((parts[0].bitrate_bps or 64000) / 1000)))
        target_bitrate = args.bitrate or f"{default_kbps}k"
        workers = min(len(parts), os.cpu_count() or 4)
        parallel_note = f", {workers}x parallel" if len(parts) > 1 and workers > 1 else ""
        encode_mode = f"AAC encode ({aac_encoder} @ {target_bitrate}{parallel_note})"

    fallback_titles = derive_chapter_titles(parts, book_title)
    chapters, chapter_source = build_merged_chapters(
        parts,
        fallback_titles,
        external_source_label=external_chapter_source,
    )
    total_ms = sum(p.duration_ms for p in parts)

    print(f"Judul   : {book_title}")
    if artist:
        print(f"Artist  : {artist}")
    print(f"Durasi  : {format_duration(total_ms)} ({len(chapters)} chapter — {chapter_source})")
    print(f"Mode    : {encode_mode}")
    if cover_path:
        print(f"Cover   : {cover_path.name} (file folder)")
    elif parts[0].has_embedded_art:
        print(f"Cover   : tertanam di {parts[0].path.name}")
    else:
        print("Cover   : tidak ditemukan")
    print(f"Output  : {output_m4b}")
    print("Chapters:")
    for idx, ch in enumerate(chapters, start=1):
        print(f"  {idx:02d}. [{format_duration(ch.start_ms)}] {ch.title} ({format_duration(ch.end_ms - ch.start_ms)})")

    if args.dry_run:
        return 0

    output_m4b.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="merge_m4b_") as tmp_str:
        tmp_dir = Path(tmp_str)

        use_parallel_encode = not lossless and len(parts) > 1
        if use_parallel_encode:
            target_sr = parts[0].sample_rate or 44100
            target_ch = parts[0].channels or 2
            workers = min(len(parts), os.cpu_count() or 4)
            print(f"\nMeng-encode {len(parts)} bagian secara paralel ({workers} worker, {aac_encoder} @ {target_bitrate})...")
            encoded_paths: list[Path | None] = [None] * len(parts)
            with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
                future_to_idx = {
                    pool.submit(
                        encode_part_to_aac,
                        ffmpeg_bin,
                        aac_encoder,
                        part.path,
                        tmp_dir / f"part_{idx:04d}.m4a",
                        target_bitrate or "64k",
                        target_sr,
                        target_ch,
                    ): idx
                    for idx, part in enumerate(parts)
                }
                completed = 0
                for fut in concurrent.futures.as_completed(future_to_idx):
                    idx = future_to_idx[fut]
                    encoded_paths[idx] = fut.result()
                    completed += 1
                    print(f"  [{completed}/{len(parts)}] selesai: {parts[idx].path.name}", flush=True)
            concat_inputs = [p for p in encoded_paths if p is not None]
        else:
            concat_inputs = [p.path for p in parts]

        concat_file = tmp_dir / "concat.txt"
        concat_file.write_text(
            "\n".join(format_concat_entry(p) for p in concat_inputs) + "\n",
            encoding="utf-8",
        )

        meta_file = tmp_dir / "ffmetadata.txt"
        meta_file.write_text(
            build_ffmetadata(chapters, book_title, artist),
            encoding="utf-8",
        )

        extracted_cover: Path | None = None
        if cover_path is None and parts[0].has_embedded_art:
            extracted_cover = tmp_dir / "embedded_cover.jpg"
            extract_cmd = [
                ffmpeg_bin,
                "-y",
                "-v",
                "error",
                "-i",
                str(parts[0].path),
                "-an",
                "-vcodec",
                "mjpeg",
                "-frames:v",
                "1",
                str(extracted_cover),
            ]
            subprocess.run(extract_cmd, check=True)
            cover_path = extracted_cover

        cmd: list[str] = [
            ffmpeg_bin,
            "-y",
            "-f",
            "concat",
            "-safe",
            "0",
            "-i",
            str(concat_file),
            "-i",
            str(meta_file),
        ]
        if cover_path is not None:
            cmd.extend(["-i", str(cover_path)])

        cmd.extend(["-map", "0:a:0", "-map_metadata", "1", "-map_chapters", "1"])

        if lossless or use_parallel_encode:
            cmd.extend(["-c:a", "copy"])
        else:
            cmd.extend(["-c:a", aac_encoder, "-b:a", target_bitrate or "64k"])

        if cover_path is not None:
            cmd.extend(["-map", "2:v:0", "-disposition:v:0", "attached_pic"])
            if cover_path.suffix.lower() in {".jpg", ".jpeg", ".png"}:
                cmd.extend(["-c:v", "copy"])
            else:
                cmd.extend(["-c:v", "mjpeg"])

        cmd.extend(["-f", "mp4", "-movflags", "+faststart", str(output_m4b)])

        print("\nMenjalankan ffmpeg mux + faststart...")
        subprocess.run(cmd, check=True)

    size_mb = output_m4b.stat().st_size / (1024 * 1024)
    print(f"\nSelesai! {output_m4b} ({size_mb:.2f} MB)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
