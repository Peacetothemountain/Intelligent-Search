package com.pixel.intelligentsearch.core.ui.icons.rounded

import com.pixel.intelligentsearch.core.ui.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import com.pixel.intelligentsearch.core.ui.icons.icon

// The `Icons.Rounded` icons the app uses, as `material-icons-extended` draws them; see [icon].

val Icons.Rounded.Pause: ImageVector
    get() = _pause ?: icon("Rounded.Pause", "M8,19c1.1,0,2-.9,2-2L10,7c0-1.1-.9-2-2-2s-2,.9-2,2v10c0,1.1.9,2,2,2zM14,7v10c0,1.1.9,2,2,2s2-.9,2-2L18,7c0-1.1-.9-2-2-2s-2,.9-2,2z").also { _pause = it }

private var _pause: ImageVector? = null

val Icons.Rounded.PlayArrow: ImageVector
    get() = _playArrow ?: icon("Rounded.PlayArrow", "M8,6.82v10.36c0,.79.87,1.27,1.54.84l8.14-5.18c.62-.39.62-1.29,0-1.69L9.54,5.98C8.87,5.55,8,6.03,8,6.82z").also { _playArrow = it }

private var _playArrow: ImageVector? = null

val Icons.Rounded.Settings: ImageVector
    get() = _settings ?: icon("Rounded.Settings", "M19.5,12.0c0,-0.23,-0.01,-0.45,-0.03,-0.68l1.86,-1.41c0.4,-0.3,0.51,-0.86,0.26,-1.3l-1.87,-3.23c-0.25,-0.44,-0.79,-0.62,-1.25,-0.42l-2.15,0.91c-0.37,-0.26,-0.76,-0.49,-1.17,-0.68l-0.29,-2.31C14.8,2.38,14.37,2,13.87,2h-3.73C9.63,2,9.2,2.38,9.14,2.88L8.85,5.19c-0.41,0.19,-0.8,0.42,-1.17,0.68L5.53,4.96c-0.46,-0.2,-1.0,-0.02,-1.25,0.42L2.41,8.62c-0.25,0.44,-0.14,0.99,0.26,1.3l1.86,1.41C4.51,11.55,4.5,11.77,4.5,12.0s0.01,0.45,0.03,0.68l-1.86,1.41c-0.4,0.3,-0.51,0.86,-0.26,1.3l1.87,3.23c0.25,0.44,0.79,0.62,1.25,0.42l2.15,-0.91c0.37,0.26,0.76,0.49,1.17,0.68l0.29,2.31C9.2,21.62,9.63,22.0,10.13,22.0h3.73c0.5,0,0.93,-0.38,0.99,-0.88l0.29,-2.31c0.41,-0.19,0.8,-0.42,1.17,-0.68l2.15,0.91c0.46,0.2,1,0.02,1.25,-0.42l1.87,-3.23c0.25,-0.44,0.14,-0.99,-0.26,-1.3l-1.86,-1.41C19.49,12.45,19.5,12.23,19.5,12.0zM12.04,15.5c-1.93,0,-3.5,-1.57,-3.5,-3.5s1.57,-3.5,3.5,-3.5s3.5,1.57,3.5,3.5S13.97,15.5,12.04,15.5z").also { _settings = it }

private var _settings: ImageVector? = null

val Icons.Rounded.SkipNext: ImageVector
    get() = _skipNext ?: icon("Rounded.SkipNext", "M7.58,16.89l5.77-4.07c.56-.4.56-1.24,0-1.63L7.58,7.11C6.91,6.65,6,7.12,6,7.93v8.14c0,.81.91,1.28,1.58.82zM16,7v10c0,.55.45,1,1,1s1-.45,1-1V7c0-.55-.45-1-1-1s-1,.45-1,1z").also { _skipNext = it }

private var _skipNext: ImageVector? = null

val Icons.Rounded.SkipPrevious: ImageVector
    get() = _skipPrevious ?: icon("Rounded.SkipPrevious", "M7,6c.55,0,1,.45,1,1v10c0,.55-.45,1-1,1s-1-.45-1-1L6,7c0-.55.45-1,1-1zM10.66,12.82l5.77,4.07c.66.47,1.58-.01,1.58-.82L18.01,7.93c0-.81-.91-1.28-1.58-.82l-5.77,4.07c-.57.4-.57,1.24,0,1.64z").also { _skipPrevious = it }

private var _skipPrevious: ImageVector? = null
