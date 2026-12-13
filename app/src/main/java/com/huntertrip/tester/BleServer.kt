package com.huntertrip.tester

import android.bluetooth.*
import android.content.Context
import java.util.UUID

class BleServer(private val context: Context, private val log: (String,String,String?) -> Unit, private val receive: (ByteArray) -> Unit) {
    private var server: BluetoothGattServer?=null
    fun open(manager: BluetoothManager): Boolean {
        server=manager.openGattServer(context, object: BluetoothGattServerCallback() {
            override fun onServiceAdded(status:Int,service:BluetoothGattService) { log("SERVER_SERVICE_ADDED","","status=$status service=${service.uuid}") }
            override fun onConnectionStateChange(device:BluetoothDevice,status:Int,newState:Int) { log("SERVER_CONNECTION","", "${device.address} status=$status state=$newState") }
            override fun onCharacteristicWriteRequest(device:BluetoothDevice,requestId:Int,characteristic:BluetoothGattCharacteristic,preparedWrite:Boolean,responseNeeded:Boolean,offset:Int,value:ByteArray) {
                log("SERVER_WRITE","RX","${device.address} status=0 uuid=${characteristic.uuid} bytes=${PacketEncoder.hex(value)}")
                receive(value.copyOf()); if(responseNeeded) server?.sendResponse(device,requestId,BluetoothGatt.GATT_SUCCESS,offset,null)
            }
        }) ?: return false
        val service=BluetoothGattService(UUID.fromString(PacketEncoder.SERVICE),BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val ch=BluetoothGattCharacteristic(UUID.fromString(PacketEncoder.CHARACTERISTIC),BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,BluetoothGattCharacteristic.PERMISSION_WRITE)
        service.addCharacteristic(ch); val added=server?.addService(service) ?: false; log("SERVER_OPEN","", "service=${PacketEncoder.SERVICE} add=$added"); return true
    }
    fun close() { runCatching { server?.close() }; server=null; log("SERVER_CLOSED","",null) }
}
