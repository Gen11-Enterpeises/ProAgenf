package com.personalguardian.accountability.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.personalguardian.accountability.GuardianApplication
import com.personalguardian.accountability.util.PermissionUtils

class SplashActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = GuardianApplication.from(this)

        val destination = if (app.secureKeyStore.onboardingDone && PermissionUtils.allCorePermissionsGranted(this)) {
            MainActivity::class.java
        } else {
            OnboardingActivity::class.java
        }
        startActivity(Intent(this, destination))
        finish()
    }
}
