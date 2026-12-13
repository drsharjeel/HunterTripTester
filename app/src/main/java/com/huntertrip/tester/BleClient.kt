package com.huntertrip.tester

import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

class BleClient(private val context: Context, private val log: (String,String,String?) -> Unit, private val servicesReady: (BluetoothGatt, BluetoothGattCharacteristic) -> Unit) {
    var gatt: BluetoothGatt? = null; private set
    private var connectingAt = 0L
    private var connectedAt = 0L
    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            val connected = newState == BluetoothProfile.STATE_CONNECTED
            val now=System.currentTimeMillis()
            log(if(connected) "GATT_CONNECTED" else "GATT_DISCONNECTED", "", "status=$status state=$newState connectLatency=${if(connectedAt==0L) now-connectingAt else 0}ms connectionDuration=${if(connectedAt>0) now-connectedAt else 0}ms")
            if (connected) { connectedAt=now; g.discoverServices() } else { connectedAt=0; g.close(); if(gatt===g) gatt=null }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            log("SERVICES_DISCOVERED", "", "status=$status")
            g.services.forEach { s -> log("SERVICE", "", s.uuid.toString()); s.characteristics.forEach { c -> log("CHARACTERISTIC", "", "${c.uuid} properties=0x${c.properties.toString(16)}"); c.descriptors.forEach { d -> log("DESCRIPTOR", "",d.uuid.toString()) } } }
            if(status==BluetoothGatt.GATT_SUCCESS) {
                val c=g.getService(UUID.fromString(PacketEncoder.SERVICE))?.getCharacteristic(UUID.fromString(PacketEncoder.CHARACTERISTIC))
                if(c!=null) Handler(Looper.getMainLooper()).postDelayed({ servicesReady(g,c) },200) else log("TARGET_CHARACTERISTIC_MISSING","",PacketEncoder.CHARACTERISTIC)
            }
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { log("WRITE_CALLBACK","TX","status=$status uuid=${c.uuid}") }
    }
    @Suppress("DEPRECATION") fun connect(device: BluetoothDevice) { disconnect(); connectingAt=System.currentTimeMillis(); connectedAt=0; gatt=if(Build.VERSION.SDK_INT>=23) device.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE) else device.connectGatt(context,false,callback) }
    @Suppress("DEPRECATION") fun write(c: BluetoothGattCharacteristic, bytes: ByteArray): Boolean {
        val g=gatt?:return false; c.writeType=if(c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE!=0) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return if(Build.VERSION.SDK_INT>=33) g.writeCharacteristic(c,bytes,c.writeType)==BluetoothStatusCodes.SUCCESS else { c.value=bytes; g.writeCharacteristic(c) }
    }
    fun disconnect() { gatt?.let { runCatching { it.disconnect() }; runCatching { it.close() } }; gatt=null }
}
