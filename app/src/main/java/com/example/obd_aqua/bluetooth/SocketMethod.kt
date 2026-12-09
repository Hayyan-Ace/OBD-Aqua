package com.example.obd_aqua.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.util.UUID

/** The three ways to open an RFCOMM socket. Many ELM327 clones accept only one of them. */
enum class SocketMethod(val label: String) {
    SECURE("secure SPP"),
    INSECURE("insecure SPP"),
    REFLECTION("createRfcommSocket(1)");

    @SuppressLint("MissingPermission")
    fun create(device: BluetoothDevice): BluetoothSocket = when (this) {
        SECURE -> device.createRfcommSocketToServiceRecord(SPP_UUID)
        INSECURE -> device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
        // Hidden API: connects straight to RFCOMM channel 1 without an SDP lookup.
        REFLECTION -> device.javaClass
            .getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            .invoke(device, 1) as BluetoothSocket
    }

    companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        /** The method that worked last time first, then the rest in the default order. */
        fun order(preferred: SocketMethod?): List<SocketMethod> =
            listOfNotNull(preferred) + entries.filter { it != preferred }
    }
}
