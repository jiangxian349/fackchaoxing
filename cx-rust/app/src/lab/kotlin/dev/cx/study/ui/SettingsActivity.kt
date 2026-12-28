package dev.cx.study.ui

import android.app.Activity
import android.util.Log

/** Exercise the same full-window panel as the module. */
class SettingsActivity:Activity(){
    override fun onResume(){
        super.onResume()
        HostPanel.show(this,applicationInfo,{Log.i("CxStudyLabUI",it)},true)
    }
    override fun onDestroy(){HostPanel.destroy(this);super.onDestroy()}
}
