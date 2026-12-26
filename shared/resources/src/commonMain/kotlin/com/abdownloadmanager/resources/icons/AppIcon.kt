package com.abdownloadmanager.resources.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

val ABDMIcons.AppIcon: ImageVector
    get() = _AppIcon ?: ImageVector.Builder(
        name = "AppIcon",
        defaultWidth = 48.dp,
        defaultHeight = 48.dp,
        viewportWidth = 48f,
        viewportHeight = 48f
    ).apply {
        addPath(
            pathData = addPathNodes("M21,13h6v13h6l-9,10l-9,-10h6z"),
            fill = SolidColor(Color(0xFF2DD4BF)),
        )
        addPath(
            pathData = addPathNodes("M8.5,31A17,17 0,0 1,14 10.5 M39.5,31A17,17 0,0 0,34 10.5 M13,41h22"),
            stroke = SolidColor(Color(0xFFF59E0B)),
            strokeLineWidth = 3.5f,
            strokeLineCap = StrokeCap.Round,
        )
    }.build().also { _AppIcon = it }

private var _AppIcon: ImageVector? = null
