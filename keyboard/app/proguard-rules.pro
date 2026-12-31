# Keep InputMethodService entry point
-keep class com.ehroz.keyboard.ime.KbdService { *; }
-keep class com.ehroz.keyboard.settings.SettingsActivity { *; }
-keep class com.ehroz.keyboard.settings.OnboardingActivity { *; }

# Keep custom View constructors for XML inflation if used
-keepclassmembers class com.ehroz.keyboard.ime.KeyboardView {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
}
