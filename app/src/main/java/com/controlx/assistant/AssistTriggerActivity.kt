package com.controlx.assistant

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import com.controlx.overlay.OverlayController

class AssistTriggerActivity : Activity() {
    private var controller: OverlayController? = null
    private var waitingForPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xff0b1121.toInt()
        window.navigationBarColor = 0xff10182a.toInt()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        waitingForPermission = savedInstanceState?.getBoolean("waiting") == true
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (controller == null && !isFinishing) {
                val current = OverlayController(this)
                controller = current
                current.onOverlayVisibilityChanged = { if (!it) finish() }
                if (!current.show()) finish()
            }
        } else if (!waitingForPermission) {
            waitingForPermission = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("waiting", waitingForPermission)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        waitingForPermission = false
        if (code == 1 && results.firstOrNull() != PackageManager.PERMISSION_GRANTED) finish()
    }

    override fun onStop() {
        controller?.onOverlayVisibilityChanged = null
        controller?.destroy()
        controller = null
        if (!waitingForPermission) finish()
        super.onStop()
    }
}
