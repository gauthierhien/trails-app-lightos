package com.gauthierhien.trails

import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.ClientToolManifest
import com.thelightphone.toolmanager.FileBrowserSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Folder (under files/shared) where the Tool Manager drops the user's .gpx files. One segment only: the Tool Manager rejects paths with a slash. */
const val TRACKS_DIR = "tracks"

@EntryPoint
object TrailsEntryPoint : LightEntryPoint {
    private val _toolManagerUpdates = MutableStateFlow(0L)

    /** Ticks when files changed through the Tool Manager; open screens rescan. */
    val toolManagerUpdates: StateFlow<Long> = _toolManagerUpdates.asStateFlow()

    override fun getToolManagerManifest(): ClientToolManifest =
        ClientToolManifest(
            title = "Trails",
            roots = listOf(
                ClientLeafNode(
                    FileBrowserSpec(
                        label = "Tracks",
                        path = TRACKS_DIR,
                        headerText = "Upload .gpx files. Trails lists them, and you can " +
                            "download the map around each track for offline use.",
                    ),
                    canBeBackedUp = true,
                ),
                ClientLeafNode(
                    FileBrowserSpec(label = "Spikes", path = com.gauthierhien.trails.spikes.SPIKES_DIR, headerText = "GAU-558 logs."),
                    canBeBackedUp = false,
                ),
            ),
        )

    override suspend fun onToolManagerDataUpdate() {
        _toolManagerUpdates.value = System.currentTimeMillis()
    }
}
