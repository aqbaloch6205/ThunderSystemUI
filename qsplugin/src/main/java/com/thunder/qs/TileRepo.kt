package com.thunder.qs

import android.app.NotificationManager
import android.app.UiModeManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.telephony.TelephonyManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.thunder.qs.ui.QsIcon

class QsTile(
    val id: String,
    val label: String,
    val icon: QsIcon,
    val click: () -> Unit,
    val longClick: () -> Unit
) {
    var active by mutableStateOf(false)
    var sub by mutableStateOf<String?>(null)
}

/**
 * The tiles of this first version, built on platform services. Every service comes from [context] = SystemUI's own
 * context (never the plugin's): the calls run as SystemUI's uid, and the op package has to match it.
 * Stock SystemUI tiles are not bridged yet (see HOOKS.md, phase 2).
 */
class TileRepo(private val context: Context, private val collapse: () -> Unit) {

    private val cr = context.contentResolver
    private var torch = false
    private var torchId: String? = null
    private var camera: CameraManager? = null
    private var torchCallback: CameraManager.TorchCallback? = null
    private var after: (() -> Unit)? = null

    val tiles: List<QsTile> = listOf(
        QsTile("wifi", "Wi-Fi", QsIcon.WIFI, ::toggleWifi) { open(Settings.ACTION_WIFI_SETTINGS) },
        QsTile("bt", "Bluetooth", QsIcon.BLUETOOTH, ::toggleBluetooth) { open(Settings.ACTION_BLUETOOTH_SETTINGS) },
        QsTile("data", "Mobile data", QsIcon.DATA, ::toggleData) { open(Settings.ACTION_DATA_ROAMING_SETTINGS) },
        QsTile("air", "Airplane", QsIcon.AIRPLANE, ::toggleAirplane) { open(Settings.ACTION_AIRPLANE_MODE_SETTINGS) },
        QsTile("torch", "Flashlight", QsIcon.TORCH, ::toggleTorch) { toggleTorch() },
        QsTile("rotate", "Auto-rotate", QsIcon.ROTATE, ::toggleRotate) { open(Settings.ACTION_DISPLAY_SETTINGS) },
        QsTile("dnd", "Do not disturb", QsIcon.DND, ::toggleDnd) { open(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS) },
        QsTile("saver", "Battery saver", QsIcon.SAVER, ::toggleSaver) { open(Settings.ACTION_BATTERY_SAVER_SETTINGS) },
        QsTile("loc", "Location", QsIcon.LOCATION, ::toggleLocation) { open(Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
        QsTile("dark", "Dark theme", QsIcon.DARK, ::toggleDark) { open(Settings.ACTION_DISPLAY_SETTINGS) }
    )

    fun start() {
        try {
            val cam = context.getSystemService(CameraManager::class.java) ?: return
            camera = cam
            torchId = cam.cameraIdList.firstOrNull {
                val c = cam.getCameraCharacteristics(it)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
            val cb = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == torchId) {
                        torch = enabled
                        tile("torch").active = enabled
                    }
                }
            }
            torchCallback = cb
            cam.registerTorchCallback(cb, null)
        } catch (_: Throwable) {
        }
        refresh()
    }

    fun stop() {
        try { torchCallback?.let { camera?.unregisterTorchCallback(it) } } catch (_: Throwable) {}
    }

    /** Re-reads every tile. Called when the panel opens and shortly after a click. */
    fun refresh() {
        safe {
            val wifi = context.getSystemService(WifiManager::class.java)
            tile("wifi").active = wifi.isWifiEnabled
            @Suppress("DEPRECATION")
            tile("wifi").sub = if (wifi.isWifiEnabled) {
                wifi.connectionInfo?.ssid?.trim('"')?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }
            } else null
        }
        safe { tile("bt").active = context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true }
        safe { tile("data").active = context.getSystemService(TelephonyManager::class.java).isDataEnabled }
        safe { tile("air").active = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1 }
        tile("torch").active = torch
        safe { tile("rotate").active = Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1 }
        safe {
            val f = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter
            tile("dnd").active = f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }
        safe { tile("saver").active = context.getSystemService(PowerManager::class.java).isPowerSaveMode }
        safe { tile("loc").active = context.getSystemService(LocationManager::class.java).isLocationEnabled }
        safe { tile("dark").active = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
    }

    private fun tile(id: String) = tiles.first { it.id == id }

    private inline fun safe(block: () -> Unit) {
        try { block() } catch (_: Throwable) {}
    }

    private fun then(action: () -> Unit) {
        safe(action)
        after?.invoke() // the controller re-reads the tiles a moment later, the platform needs time to apply it
    }

    fun onChanged(callback: () -> Unit) {
        after = callback
    }

    private fun open(action: String) {
        safe {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            collapse()
        }
    }

    @Suppress("DEPRECATION")
    private fun toggleWifi() = then {
        val w = context.getSystemService(WifiManager::class.java)
        w.isWifiEnabled = !w.isWifiEnabled
    }

    @Suppress("DEPRECATION")
    private fun toggleBluetooth() = then {
        val a = context.getSystemService(BluetoothManager::class.java).adapter
        if (a.isEnabled) a.disable() else a.enable()
    }

    private fun toggleData() = then {
        val t = context.getSystemService(TelephonyManager::class.java)
        t.isDataEnabled = !t.isDataEnabled
    }

    private fun toggleAirplane() = then {
        val on = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        if (cm.callHidden("setAirplaneMode", !on) == null) {
            Settings.Global.putInt(cr, Settings.Global.AIRPLANE_MODE_ON, if (on) 0 else 1)
            context.sendBroadcast(Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).putExtra("state", !on))
        }
    }

    private fun toggleTorch() = then {
        val id = torchId ?: return@then
        camera?.setTorchMode(id, !torch)
    }

    private fun toggleRotate() = then {
        val on = Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, if (on) 0 else 1)
    }

    private fun toggleDnd() = then {
        val nm = context.getSystemService(NotificationManager::class.java)
        val off = nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
        nm.setInterruptionFilter(if (off) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
    }

    private fun toggleSaver() = then {
        val pm = context.getSystemService(PowerManager::class.java)
        pm.callHidden("setPowerSaveModeEnabled", !pm.isPowerSaveMode)
    }

    private fun toggleLocation() = then {
        val lm = context.getSystemService(LocationManager::class.java)
        lm.callHidden("setLocationEnabledForUser", !lm.isLocationEnabled, Process.myUserHandle())
    }

    private fun toggleDark() = then {
        val um = context.getSystemService(UiModeManager::class.java)
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        um.setNightModeActivated(!night)
    }
}
