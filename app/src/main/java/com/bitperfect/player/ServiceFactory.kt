package com.bitperfect.player

import android.content.Context
import android.content.Intent

/** Convenience factory kept separate for callers that build service intents. */
fun playbackServiceIntent(context: Context): Intent =
    Intent(context, PlaybackService::class.java)
