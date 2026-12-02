package com.emir.gym

import android.app.Application
import com.emir.gym.reminder.ReminderNotifier
import com.emir.gym.reminder.ReminderScheduler
import com.emir.gym.rest.RestNotifier

class GymApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Bildirim kanali surec acilisinda (alarm sureci yeniden baslatsa da) hazir olur.
        RestNotifier.ensureChannel(this)
        ReminderNotifier.ensureChannels(this)
        com.emir.gym.workout.WorkoutModeNotifier.ensureChannel(this)
        com.emir.gym.reminder.WaterTracker.ensureChannel(this)
        // Hatirlatma alarmlari: acilista (ayarlara gore) yeniden kurulur; kapaliysa iptal edilir.
        ReminderScheduler.rescheduleAll(this)
    }
}
