package com.emir.gym

import android.app.Application
import com.emir.gym.rest.RestNotifier

class GymApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Bildirim kanali surec acilisinda (alarm sureci yeniden baslatsa da) hazir olur.
        RestNotifier.ensureChannel(this)
    }
}
