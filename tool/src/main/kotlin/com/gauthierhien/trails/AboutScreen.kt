package com.gauthierhien.trails

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp

/** Map and relief sources, and what Trails sends off the phone. */
class AboutScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    @Composable
    override fun Content() {
        TrailsScaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(LightIcons.BACK, onClick = { goBack() }),
                center = LightTopBarCenter.Text("About"),
                modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
            )
            LightScrollView(Modifier.weight(1f).padding(horizontal = 1f.gridUnitsAsDp())) {
                Section("Trails", "GPX tracks on an offline topographic map.")
                Section(
                    "Map",
                    "Map data © OpenStreetMap contributors, available under the Open Database License " +
                        "(openstreetmap.org/copyright). Vector tiles by OpenFreeMap (openfreemap.org), " +
                        "in the OpenMapTiles schema (openmaptiles.org).",
                )
                Section("Relief", RELIEF_CREDITS)
                Section(
                    "What leaves the phone",
                    "Nothing, except map downloads you start yourself. They ask tiles.openfreemap.org " +
                        "and Amazon S3 (elevation-tiles-prod) for the area around a track, so those " +
                        "servers can see roughly where your tracks are. Tracks, positions and settings " +
                        "stay on the phone. The GPS only runs while Follow is on screen.",
                )
            }
        }
    }

    @Composable
    private fun Section(title: String, body: String) {
        LightText(title, LightTextVariant.Copy, modifier = Modifier.fillMaxWidth().padding(top = 0.75f.gridUnitsAsDp()))
        LightText(body, LightTextVariant.Fine, lighten = true, modifier = Modifier.fillMaxWidth().padding(bottom = 0.75f.gridUnitsAsDp()))
    }
}

/** Attribution required by the Terrain Tiles sources (tilezen/joerd docs/attribution.md). */
private val RELIEF_CREDITS = listOf(
    "Elevation from Terrain Tiles (registry.opendata.aws/terrain-tiles).",
    "ArcticDEM terrain data DEM(s) were created from DigitalGlobe, Inc., imagery and funded under National Science Foundation awards 1043681, 1559691, and 1542736;",
    "Australia terrain data © Commonwealth of Australia (Geoscience Australia) 2017;",
    "Austria terrain data © offene Daten Österreichs – Digitales Geländemodell (DGM) Österreich;",
    "Canada terrain data contains information licensed under the Open Government Licence – Canada;",
    "Europe terrain data produced using Copernicus data and information funded by the European Union - EU-DEM layers;",
    "Global ETOPO1 terrain data U.S. National Oceanic and Atmospheric Administration",
    "Mexico terrain data source: INEGI, Continental relief, 2016;",
    "New Zealand terrain data Copyright 2011 Crown copyright (c) Land Information New Zealand and the New Zealand Government (All rights reserved);",
    "Norway terrain data © Kartverket;",
    "United Kingdom terrain data © Environment Agency copyright and/or database right 2015. All rights reserved;",
    "United States 3DEP (formerly NED) and global GMTED2010 and SRTM terrain data courtesy of the U.S. Geological Survey.",
).joinToString("\n")
