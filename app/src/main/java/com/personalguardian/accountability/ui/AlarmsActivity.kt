package com.personalguardian.accountability.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import android.provider.AlarmClock
import androidx.appcompat.app.AppCompatActivity
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.databinding.ActivityAlarmsBinding
import com.personalguardian.accountability.service.MorningBriefingReceiver
import com.personalguardian.accountability.service.StudyReminderReceiver
import java.util.Calendar

class AlarmsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAlarmsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAlarmsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val keyStore = GuardianApplication.from(this).secureKeyStore

        refreshLabels()

        binding.setWakeTimeButton.setOnClickListener {
            pickTime(keyStore.wakeUpMinutesOfDay) { minutesOfDay ->
                keyStore.wakeUpMinutesOfDay = minutesOfDay
                refreshLabels()
                openSystemAlarm(minutesOfDay)
            }
        }

        binding.setStudyStartButton.setOnClickListener {
            pickTime(keyStore.studyStartMinutesOfDay) { minutesOfDay ->
                keyStore.studyStartMinutesOfDay = minutesOfDay
                refreshLabels()
                StudyReminderReceiver.schedule(this, minutesOfDay, "Time to start studying")
            }
        }

        binding.setStudyEndButton.setOnClickListener {
            pickTime(keyStore.studyEndMinutesOfDay) { minutesOfDay ->
                keyStore.studyEndMinutesOfDay = minutesOfDay
                refreshLabels()
                StudyReminderReceiver.schedule(this, minutesOfDay, "Study session ending")
            }
        }

        binding.setMorningBriefingButton.setOnClickListener {
            pickTime(keyStore.morningBriefingMinutesOfDay) { minutesOfDay ->
                keyStore.morningBriefingMinutesOfDay = minutesOfDay
                refreshLabels()
                MorningBriefingReceiver.schedule(this, minutesOfDay)
            }
        }
    }

    private fun pickTime(currentMinutesOfDay: Int, onPicked: (Int) -> Unit) {
        val cal = Calendar.getInstance()
        val initialHour = if (currentMinutesOfDay >= 0) currentMinutesOfDay / 60 else cal.get(Calendar.HOUR_OF_DAY)
        val initialMinute = if (currentMinutesOfDay >= 0) currentMinutesOfDay % 60 else cal.get(Calendar.MINUTE)

        TimePickerDialog(this, { _, hour, minute ->
            onPicked(hour * 60 + minute)
        }, initialHour, initialMinute, true).show()
    }

    /** Delegates the actual alarm (sound, snooze, lock-screen UI) to the phone's own Clock app. */
    private fun openSystemAlarm(minutesOfDay: Int) {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, minutesOfDay / 60)
            putExtra(AlarmClock.EXTRA_MINUTES, minutesOfDay % 60)
            putExtra(AlarmClock.EXTRA_MESSAGE, "Wake up (Guardian)")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        } else {
            android.widget.Toast.makeText(this, "No Clock app found to set the alarm in.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshLabels() {
        val keyStore = GuardianApplication.from(this).secureKeyStore
        binding.wakeTimeValue.text = formatMinutesOfDay(keyStore.wakeUpMinutesOfDay)
        binding.studyStartValue.text = formatMinutesOfDay(keyStore.studyStartMinutesOfDay)
        binding.studyEndValue.text = formatMinutesOfDay(keyStore.studyEndMinutesOfDay)
        binding.morningBriefingValue.text = formatMinutesOfDay(keyStore.morningBriefingMinutesOfDay)
    }

    private fun formatMinutesOfDay(minutesOfDay: Int): String {
        if (minutesOfDay < 0) return "Not set"
        val hour = minutesOfDay / 60
        val minute = minutesOfDay % 60
        val amPm = if (hour < 12) "AM" else "PM"
        val displayHour = when {
            hour == 0 -> 12
            hour > 12 -> hour - 12
            else -> hour
        }
        return "%d:%02d %s".format(displayHour, minute, amPm)
    }
}
