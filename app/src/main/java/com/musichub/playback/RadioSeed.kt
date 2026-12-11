package com.musichub.playback

internal fun canAttachRadioSeed(seed: String, current: String?, queueSize: Int, sessionCurrent: Boolean): Boolean =
    sessionCurrent && current == seed && queueSize == 1
