package com.hinalauncher.rgss

import org.libsdl.app.SDLActivity

class RgssActivity : SDLActivity() {
    override fun getLibraries(): Array<String> {
        return arrayOf(
            "SDL2",
            "SDL2_image",
            "SDL2_ttf",
            "SDL2_sound",
            "rgss_openal",
            "ruby",
            "mkxp-z"
        )
    }
}
