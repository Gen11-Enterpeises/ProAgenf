# Keep Room entities/DAOs
-keep class com.personalguardian.accountability.data.** { *; }

# Keep AccessibilityService + BroadcastReceivers (invoked by the system via reflection/manifest)
-keep class com.personalguardian.accountability.service.** { *; }

# Keep model classes used for JSON (org.json) serialization with the AI client
-keepclassmembers class com.personalguardian.accountability.ai.** { *; }
