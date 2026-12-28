# These names are part of the module's public Android, Xposed and JNI contracts.
-keep class dev.cx.study.hook.StudyModule { *; }
-keep class dev.cx.study.platform.Native { *; }
-keep class dev.cx.study.ui.SettingsActivity { *; }
-keep class dev.cx.study.ui.SettingsModel { public <init>(android.app.Application); }
