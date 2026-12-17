package com.daegu.trafficalert.monitor

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.daegu.trafficalert.data.AlertActivationGateStore
import com.daegu.trafficalert.domain.AlertGateBlockReason

/**
 * 등록된 내 차 블루투스 연결/해제를 감지해 관제를 무조작(Zero-Touch) 자동 시작·종료한다.
 * - 시동 ON (차량 블루투스 연결) -> TrafficMonitorService 자동 시작 + 3초 출발 브리핑
 * - 시동 OFF (차량 블루투스 해제) -> TrafficMonitorService 자동 종료 + 학습 트립 저장
 */
class CarBluetoothReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != BluetoothDevice.ACTION_ACL_CONNECTED &&
            action != BluetoothDevice.ACTION_ACL_DISCONNECTED
        ) {
            return
        }

        val savedCar = CarBluetoothHelper.getSavedCarName(context)
        if (savedCar.isBlank()) return
        if (!CarBluetoothHelper.hasBluetoothPermission(context)) return

        val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
        val devName = runCatching { device?.name?.trim().orEmpty() }.getOrDefault("")
        if (devName.isBlank() || !devName.equals(savedCar, ignoreCase = true)) return

        if (action == BluetoothDevice.ACTION_ACL_CONNECTED) {
            // 다음날 첫 구동 전이거나 야간(22~06시)에는 블루투스 자동 시작도 차단 (오직 앱 직접 구동 시에만 개시)
            if (AlertActivationGateStore.evaluateNow(context, userStartedMonitorSession = false) == AlertGateBlockReason.ALLOWED) {
                TrafficMonitorService.startWithAutoGreeting(context)
            }
        } else {
            TrafficMonitorService.stop(context)
        }
    }
}

object CarBluetoothHelper {
    private const val PREFS_NAME = "car_bt_auto_monitor"
    private const val KEY_CAR_NAME = "saved_car_bt_name"

    fun hasBluetoothPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun getSavedCarName(context: Context): String =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CAR_NAME, "")
            .orEmpty()

    fun saveCarName(context: Context, name: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CAR_NAME, name.trim())
            .apply()
    }

    @SuppressLint("MissingPermission")
    fun listPairedDeviceNames(context: Context): List<String> {
        if (!hasBluetoothPermission(context)) return emptyList()
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = mgr?.adapter ?: return emptyList()
        return runCatching {
            adapter.bondedDevices
                .mapNotNull { it.name?.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
        }.getOrDefault(emptyList())
    }
}
