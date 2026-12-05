package com.example.audiobookstreamer.player

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Wraps ExoPlayer so system notifications, lock screens, and Bluetooth media buttons
 * expose chapter-based previous/next navigation and live book/chapter metadata.
 */
@OptIn(UnstableApi::class)
class ChapterAwarePlayer(
    player: Player,
    private val hasPreviousChapterProvider: () -> Boolean,
    private val hasNextChapterProvider: () -> Boolean,
    private val onPreviousChapter: () -> Unit,
    private val onNextChapter: () -> Unit,
    private val onSeekBack: () -> Unit = {},
    private val onSeekForward: () -> Unit = {},
    private val metadataProvider: () -> MediaMetadata?
) : ForwardingSimpleBasePlayer(player) {

    fun refreshChapterControls() {
        invalidateState()
    }

    override fun getState(): State {
        val state = super.getState()
        val commandsBuilder = state.availableCommands.buildUpon()
            .add(COMMAND_SEEK_BACK)
            .add(COMMAND_SEEK_FORWARD)
        if (hasPreviousChapterProvider()) {
            commandsBuilder.add(COMMAND_SEEK_TO_PREVIOUS)
            commandsBuilder.add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        } else {
            commandsBuilder.remove(COMMAND_SEEK_TO_PREVIOUS)
            commandsBuilder.remove(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        }
        if (hasNextChapterProvider()) {
            commandsBuilder.add(COMMAND_SEEK_TO_NEXT)
            commandsBuilder.add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        } else {
            commandsBuilder.remove(COMMAND_SEEK_TO_NEXT)
            commandsBuilder.remove(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        }

        val builder = state.buildUpon()
            .setAvailableCommands(commandsBuilder.build())

        val customMetadata = metadataProvider()
        if (customMetadata != null &&
            state.playlist.isNotEmpty() &&
            state.currentMediaItemIndex in state.playlist.indices
        ) {
            val updatedPlaylist = state.playlist.toMutableList()
            val currentItem = updatedPlaylist[state.currentMediaItemIndex]
            updatedPlaylist[state.currentMediaItemIndex] = currentItem.buildUpon()
                .setMediaMetadata(customMetadata)
                .build()
            builder.setPlaylist(updatedPlaylist)
        }

        return builder.build()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int
    ): ListenableFuture<*> {
        return when (seekCommand) {
            COMMAND_SEEK_TO_PREVIOUS,
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                onPreviousChapter()
                Futures.immediateVoidFuture()
            }
            COMMAND_SEEK_TO_NEXT,
            COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                onNextChapter()
                Futures.immediateVoidFuture()
            }
            COMMAND_SEEK_BACK -> {
                onSeekBack()
                Futures.immediateVoidFuture()
            }
            COMMAND_SEEK_FORWARD -> {
                onSeekForward()
                Futures.immediateVoidFuture()
            }
            else -> super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
    }
}
