#!/usr/bin/env python3
"""Prepare an .m4b audiobook for Audiobook Streamer and generate <basename>.chapters.json.

Examples:
  # Generate only the .chapters.json sidecar next to the input .m4b:
  python tools/prepare_book.py "My Book.m4b"

  # Remux with +faststart (no audio re-encoding) and write sidecar:
  python tools/prepare_book.py "My Book.m4b" --faststart --output-dir out/

  # Re-encode to mono 32k AAC +faststart (smaller size) and write sidecar:
  python tools/prepare_book.py "My Book.m4b" --compress --bitrate 32k --output-dir out/
"""

from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any


def find_tool(name: str) -> str:
    resolved = shutil.which(name)
    if not resolved:
        raise FileNotFoundError(
            f"'{name}' tidak ditemukan di PATH. Pasang ffmpeg/ffprobe terlebih dahulu."
        )
    return resolved


def run_ffprobe(ffprobe_bin: str, input_path: Path) -> dict[str, Any]:
    cmd = [
        ffprobe_bin,
        "-v",
        "quiet",
        "-print_format",
        "json",
        "-show_chapters",
        "-show_format",
        str(input_path),
    ]
    result = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", check=True)
    return json.loads(result.stdout)


def extract_title(probe_data: dict[str, Any], fallback_stem: str) -> str:
    tags = probe_data.get("format", {}).get("tags") or {}
    lowered = {str(k).lower(): str(v).strip() for k, v in tags.items() if v}
    return lowered.get("title") or lowered.get("album") or fallback_stem


def to_ms(value: Any, default_ms: int = 0) -> int:
    try:
        return max(0, round(float(value) * 1000))
    except (TypeError, ValueError):
        return default_ms


def build_sidecar_payload(probe_data: dict[str, Any], fallback_stem: str) -> dict[str, Any]:
    fmt = probe_data.get("format") or {}
    duration_ms = to_ms(fmt.get("duration"), 0)

    chapters_out: list[dict[str, Any]] = []
    for idx, ch in enumerate(probe_data.get("chapters") or []):
        start_ms = to_ms(ch.get("start_time"), 0)
        end_ms = max(start_ms, to_ms(ch.get("end_time"), start_ms))
        tags = ch.get("tags") or {}
        lowered_tags = {str(k).lower(): str(v).strip() for k, v in tags.items() if v}
        title = lowered_tags.get("title") or f"Chapter {idx + 1}"
        chapters_out.append(
            {
                "index": idx,
                "title": title,
                "start_ms": start_ms,
                "end_ms": end_ms,
            }
        )

    return {
        "title": extract_title(probe_data, fallback_stem),
        "duration_ms": duration_ms,
        "chapters": chapters_out,
    }


def run_ffmpeg(
    ffmpeg_bin: str,
    input_path: Path,
    output_m4b: Path,
    compress: bool,
    bitrate: str,
) -> None:
    cmd = [
        ffmpeg_bin,
        "-y",
        "-i",
        str(input_path),
        "-map",
        "0:a",
        "-map_chapters",
        "0",
        "-map_metadata",
        "0",
    ]
    if compress:
        cmd.extend(["-c:a", "aac", "-b:a", bitrate, "-ac", "1"])
    else:
        cmd.extend(["-c:a", "copy"])

    cmd.extend(["-movflags", "+faststart", str(output_m4b)])
    subprocess.run(cmd, check=True)


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Ekstrak chapter .m4b ke <namadasar>.chapters.json dan opsional optimasi +faststart."
    )
    parser.add_argument("input", type=Path, help="Path file .m4b sumber")
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=None,
        help="Folder keluaran (default: folder yang sama dengan file input)",
    )
    parser.add_argument(
        "--faststart",
        action="store_true",
        help="Remux audio tanpa re-encode dengan -movflags +faststart",
    )
    parser.add_argument(
        "--compress",
        action="store_true",
        help="Perkecil audio ke AAC mono dengan -movflags +faststart",
    )
    parser.add_argument(
        "--bitrate",
        default="32k",
        help="Bitrate AAC saat memakai --compress (default: 32k)",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    input_path: Path = args.input.resolve()
    if not input_path.is_file():
        print(f"Error: file tidak ditemukan: {input_path}", file=sys.stderr)
        return 1

    output_dir: Path = (args.output_dir.resolve() if args.output_dir else input_path.parent)
    output_dir.mkdir(parents=True, exist_ok=True)

    ffprobe_bin = find_tool("ffprobe")
    target_m4b = input_path

    if args.compress or args.faststart:
        ffmpeg_bin = find_tool("ffmpeg")
        candidate_out = output_dir / input_path.name
        if candidate_out == input_path:
            candidate_out = output_dir / f"{input_path.stem}.prepared{input_path.suffix}"
        run_ffmpeg(
            ffmpeg_bin=ffmpeg_bin,
            input_path=input_path,
            output_m4b=candidate_out,
            compress=args.compress,
            bitrate=args.bitrate,
        )
        target_m4b = candidate_out
        print(f"File .m4b siap: {target_m4b}")

    probe_data = run_ffprobe(ffprobe_bin, target_m4b)
    sidecar = build_sidecar_payload(probe_data, target_m4b.stem)
    sidecar_path = output_dir / f"{target_m4b.stem}.chapters.json"
    sidecar_path.write_text(json.dumps(sidecar, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    print(
        f"Sidecar tersimpan: {sidecar_path} "
        f"({len(sidecar['chapters'])} chapter, durasi {sidecar['duration_ms']} ms)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
