package com.gauthierhien.trails

import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.ClientToolManifest
import com.thelightphone.toolmanager.FileBrowserSpec

/** Folder (under files/shared) where the Tool Manager drops the user's .gpx files. */
const val TRACKS_DIR = "trails/tracks"

@EntryPoint
object TrailsEntryPoint : LightEntryPoint {
    override fun getToolManagerManifest(): ClientToolManifest =
        ClientToolManifest(
            title = "Trails",
            roots = listOf(
                ClientLeafNode(
                    FileBrowserSpec(
                        label = "Tracks",
                        path = TRACKS_DIR,
                        headerText = "Upload .gpx files. Trails lists them and, on Wi-Fi, " +
                            "downloads the map around each track once for offline use.",
                    ),
                    canBeBackedUp = true,
                ),
            ),
        )
}
