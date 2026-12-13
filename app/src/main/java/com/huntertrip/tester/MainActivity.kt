package com.huntertrip.tester

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.*
import android.bluetooth.le.ScanResult
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {
    private val bg=Color.rgb(16,19,24); private val fg=Color.rgb(230,236,240); private val accent=Color.rgb(69,214,181)
    private lateinit var adapter:BluetoothAdapter; private lateinit var btManager:BluetoothManager; private lateinit var logger:DiagnosticLogger; private lateinit var scanner:BleScanner; private lateinit var client:BleClient; private lateinit var server:BleServer
    private lateinit var connection:ConnectionManager
    private lateinit var status:TextView; private lateinit var logView:TextView
    private var characteristic:BluetoothGattCharacteristic?=null; private var target:BluetoothDevice?=null
    private val queue=ArrayDeque<ByteArray>(); private var busy=false; private var writeGeneration=0
    private val mainHandler by lazy { android.os.Handler(mainLooper) }; private var keepaliveOn=false
    private val perms=if(Build.VERSION.SDK_INT>=31) arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    override fun onCreate(savedInstanceState:Bundle?) { super.onCreate(savedInstanceState)
        window.statusBarColor=bg; window.navigationBarColor=bg
        btManager=getSystemService(BLUETOOTH_SERVICE) as BluetoothManager; adapter=btManager.adapter
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(20,12,20,10); setBackgroundColor(bg) }
        val scroll=ScrollView(this); val content=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }; scroll.addView(content); root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f)); setContentView(root)
        content.addView(label("HUNTERTRIP TESTER  0.1",24,accent)); content.addView(label("BLE diagnostics · OBSERVE ONLY by default",14,fg))
        status=label("Disconnected · no transmissions",16,fg); content.addView(status)
        logView=label("Timestamped event log",12,Color.LTGRAY); logView.maxLines=200; content.addView(logView)
        logger=DiagnosticLogger(this) { line -> runOnUiThread { logView.text=(logView.text.toString()+"\n"+line).takeLast(24000) } }
        connection=ConnectionManager { state -> status.text="Connection: ${state.name.lowercase().replace('_',' ')}" }
        scanner=BleScanner(adapter,{c,d,x->logger.add(c,d,x)}) { result -> runOnUiThread { target=result.device; status.text="RE_DISP · ${result.device.address} · RSSI ${result.rssi}" } }
        client=BleClient(this,{c,d,x->
            logger.add(c,d,x)
            if(c=="WRITE_CALLBACK") { busy=false; writeGeneration++; drain() }
            if (c=="GATT_CONNECTED") connection.transition(ConnectionManager.State.CONNECTED)
            if (c=="GATT_DISCONNECTED") { keepaliveOn=false; characteristic=null; if(connection.state!=ConnectionManager.State.DISCONNECTED) connection.transition(ConnectionManager.State.DISCONNECTED) }
        }) { _,ch -> characteristic=ch; status.text="Connected · target characteristic ready · observe only" }
        server=BleServer(this,{c,d,x->logger.add(c,d,x)}) { bytes->logger.add("PROTOCOL_RX","RX",PacketEncoder.hex(bytes)) }

        content.addView(button("Grant Bluetooth permissions") { requestPermissions(perms,10) })
        content.addView(button("Open local GATT server") { if(ensurePerm()) { val opened=server.open(btManager); status.text=if(opened) "Local GATT server open" else "Server failed" } })
        content.addView(button("Scan for RE_DISP") { if(ensurePerm()) runCatching { connection.transition(ConnectionManager.State.SCANNING); scanner.start() }.onFailure { logger.add("ERROR","",it.message) } })
        content.addView(button("Stop scan") { scanner.stop() })
        content.addView(button("Connect to found RE_DISP") { if(ensurePerm()) target?.let { connection.transition(ConnectionManager.State.CONNECTING); client.connect(it); status.text="Connecting…" } ?: toast("Scan for RE_DISP first") })
        content.addView(button("NEW DEVICE · send SHOW PIN") { confirmSend("Send HANDSHAKE_SHOW_PIN to the connected Tripper?") { enqueue(TripperProtocol.handshakeShowPin); startKeepalive() } })
        content.addView(button("PREVIOUSLY PAIRED · resume") { confirmSend("Send HANDSHAKE_RESUME, sync phone time and start documented firmware keepalives?") {
            enqueue(TripperProtocol.handshakeResume); startKeepalive()
            mainHandler.postDelayed({ enqueue(TripperProtocol.setTimeNow()) }, 450)
            mainHandler.postDelayed({ enqueue(TripperProtocol.pingFirmware) }, 850)
            mainHandler.postDelayed({ enqueue(TripperProtocol.pingFirmware) }, 1250)
        } })
        content.addView(button("Enter PIN · send confirmation") {
            val input=EditText(this).apply { inputType=InputType.TYPE_CLASS_TEXT; filters=arrayOf(InputFilter.LengthFilter(6)); hint="PIN (1–6 characters)" }
            AlertDialog.Builder(this).setTitle("Confirm Pod PIN").setView(input).setNegativeButton("Cancel",null).setPositiveButton("Send") { _,_-> runCatching { enqueue(PacketEncoder.pin(input.text.toString())) }.onFailure { toast(it.message ?: "Invalid PIN") } }.show()
        })
        content.addView(button("Disconnect") { keepaliveOn=false; scanner.stop(); if(connection.state==ConnectionManager.State.CONNECTED || connection.state==ConnectionManager.State.CONNECTING) connection.transition(ConnectionManager.State.DISCONNECTING); client.disconnect(); characteristic=null; if(connection.state==ConnectionManager.State.DISCONNECTING) connection.transition(ConnectionManager.State.DISCONNECTED) })
        content.addView(button("Export diagnostics (TXT + JSON)") { logger.export() })
        content.addView(label("Device: RE_DISP · 00:60:37:59:FD:51\nService: ${PacketEncoder.SERVICE}\nCharacteristic: ${PacketEncoder.CHARACTERISTIC}\nAll packet bytes and callbacks appear in the event log.",12,fg))
        if(Build.VERSION.SDK_INT>=23 && perms.any { checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }) requestPermissions(perms,10)
    }

    private fun startKeepalive() {
        if(keepaliveOn) return; keepaliveOn=true
        val tick=object:Runnable { override fun run() { if(!keepaliveOn) return; if(characteristic!=null && !busy && queue.isEmpty()) enqueue(TripperProtocol.pingFirmware); mainHandler.postDelayed(this,2000) } }
        mainHandler.postDelayed(tick,2000)
    }
    private fun ensurePerm():Boolean {
        if(perms.any { Build.VERSION.SDK_INT>=23 && checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED }) { requestPermissions(perms,10); toast("Grant Bluetooth permissions, then retry"); return false }
        if(!adapter.isEnabled) { toast("Turn Bluetooth on, then retry"); return false }; return true
    }
    private fun enqueue(bytes:ByteArray) {
        if(characteristic==null) { toast("Connect and discover the target characteristic first"); return }
        queue.add(bytes); logger.add("TX_QUEUED","TX",PacketEncoder.hex(bytes)); drain()
    }
    private fun drain() {
        if(busy||queue.isEmpty()) return
        val c=characteristic?:return; val bytes=queue.removeFirst(); busy=true
        val generation=++writeGeneration
        val accepted=client.write(c,bytes); logger.add("GATT_WRITE","TX","accepted=$accepted bytes=${PacketEncoder.hex(bytes)}")
        // Await onCharacteristicWrite; if Android omits it for a no-response write, time out safely.
        mainHandler.postDelayed({ if(busy && generation==writeGeneration) { busy=false; logger.add("WRITE_CALLBACK_TIMEOUT","TX","continuing after 1 s safety timeout"); drain() } },1000)
    }
    private fun confirmSend(message:String,action:()->Unit) {
        if(characteristic==null) { toast("Connect first"); return }
        AlertDialog.Builder(this).setMessage(message).setNegativeButton("Cancel",null).setPositiveButton("Transmit") { _,_-> action() }.show()
    }
    private fun label(text:String,size:Int,color:Int)=TextView(this).apply { this.text=text; textSize=size.toFloat(); setTextColor(color); setPadding(0,8,0,8) }
    private fun button(text:String,action:()->Unit)=Button(this).apply { this.text=text; setTextColor(fg); setBackgroundColor(Color.rgb(36,45,54)); gravity=Gravity.CENTER; setOnClickListener { action() }; layoutParams=ViewGroup.MarginLayoutParams(-1,-2).apply { bottomMargin=6 } }
    private fun toast(text:String)=Toast.makeText(this,text,Toast.LENGTH_SHORT).show()
    override fun onDestroy() { keepaliveOn=false; scanner.stop(); client.disconnect(); server.close(); super.onDestroy() }
}
