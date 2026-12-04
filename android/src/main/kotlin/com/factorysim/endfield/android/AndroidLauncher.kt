package com.factorysim.endfield.android

import android.content.pm.ActivityInfo
import android.os.Bundle
import com.badlogic.gdx.backends.android.AndroidApplication
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration
import com.factorysim.endfield.FactoryGameMain

class AndroidLauncher : AndroidApplication() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

        val config = AndroidApplicationConfiguration().apply {
            useAccelerometer = false
            useCompass = false
            numSamples = 4 // 4x MSAA
            useImmersiveMode = true
            useWakelock = true
        }

        initialize(FactoryGameMain(), config)
    }
}
