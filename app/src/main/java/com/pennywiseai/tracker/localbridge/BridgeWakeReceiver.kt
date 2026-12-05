package com.pennywiseai.tracker.localbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * An explicit broadcast from adb
 * (`am broadcast -n <pkg>/com.pennywiseai.tracker.localbridge.BridgeWakeReceiver`)
 * starts the app process, and the Application starts [UsbBridge]. Guarded by the DUMP
 * permission in the manifest, which adb shell holds and other apps can't get.
 */
class BridgeWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
