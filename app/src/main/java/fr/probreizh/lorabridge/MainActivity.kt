package fr.probreizh.lorabridge

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private val svc = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    private val writeUuid = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    private val notifyUuid = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
    private val cccd = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var db: QueueDb
    private lateinit var status: TextView
    private lateinit var counts: TextView
    private lateinit var endpoint: EditText
    private lateinit var token: EditText
    private var gatt: BluetoothGatt? = null
    private var writer: BluetoothGattCharacteristic? = null
    private var scanning = false
    private var location: Location? = null
    private var deviceId = "p200-meshcore"
    private val bluetooth by lazy { (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter }
    private val lm by lazy { getSystemService(Context.LOCATION_SERVICE) as LocationManager }
    private val prefs by lazy { getSharedPreferences("bridge", MODE_PRIVATE) }
    private val scan = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = try { result.device.name ?: result.scanRecord?.deviceName ?: "MeshCore" } catch (_: SecurityException) { "MeshCore" }
            log("Compagnon trouvé : $name")
            stopScan()
            try { gatt = result.device.connectGatt(this@MainActivity, false, callback, BluetoothDevice.TRANSPORT_LE) }
            catch (e: Exception) { log("Connexion BLE : ${e.message}") }
        }
        override fun onScanFailed(errorCode: Int) { scanning = false; log("Scan BLE erreur $errorCode") }
    }
    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                log("Bluetooth connecté, découverte des services")
                try { g.discoverServices() } catch (e: SecurityException) { log("BLE : ${e.message}") }
            } else {
                writer = null
                log("Bluetooth déconnecté (code $status)")
                try { g.close() } catch (_: Exception) {}
            }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val service: BluetoothGattService? = g.getService(svc)
            val notify = service?.getCharacteristic(notifyUuid)
            writer = service?.getCharacteristic(writeUuid)
            if (notify == null || writer == null) { log("Service MeshCore UART absent"); return }
            try {
                g.setCharacteristicNotification(notify, true)
                val d = notify.getDescriptor(cccd)
                if (d != null) {
                    if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, byteArrayOf(1,0))
                    else { @Suppress("DEPRECATION") d.value = byteArrayOf(1,0); @Suppress("DEPRECATION") g.writeDescriptor(d) }
                } else sendStart(g)
            } catch (e: Exception) { log("Notifications : ${e.message}") }
        }
        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) sendStart(g) else log("Activation notifications échouée : $status")
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid == notifyUuid) onFrame(value)
        }
        @Deprecated("Compatibility Android 8-12")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") val v = characteristic.value ?: return
            if (characteristic.uuid == notifyUuid) onFrame(v)
        }
    }
    private fun sendStart(g: BluetoothGatt) {
        // MeshCore CMD_APP_START = [1, protocolVersion, 6 reserved bytes, name, 0]
        val data = byteArrayOf(1, 1, 0, 0, 0, 0, 0, 0) + "ProBreizhBridge".toByteArray() + byteArrayOf(0)
        val c = writer ?: return
        try {
            if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            else { @Suppress("DEPRECATION") c.value = data; @Suppress("DEPRECATION") g.writeCharacteristic(c) }
            log("MeshCore initialisé, écoute radio active")
        } catch (e: Exception) { log("Initialisation : ${e.message}") }
    }
    private fun onFrame(bytes: ByteArray) {
        if (bytes.size < 4 || (bytes[0].toInt() and 255) != 0x88) return
        // MeshCore PUSH_CODE_LOG_RX_DATA 0x88: byte 1 SNR in quarter dB, byte 2 RSSI (signed dBm).
        // Raw packet begins at byte 3; do not upload its payload or private messages.
        val loc = location ?: run { log("Paquet RX reçu, GPS indisponible"); return }
        if (System.currentTimeMillis() - loc.time > 120_000L || loc.accuracy > 150f) {
            log("Paquet RX reçu, position GPS trop ancienne/imprécise"); return
        }
        val snr = bytes[1].toInt() / 4.0
        val rssi = bytes[2].toInt()
        val now = Instant.now().toString()
        val packetHash = MessageDigest.getInstance("SHA-256").digest(bytes.copyOfRange(3, bytes.size))
            .take(12).joinToString("") { "%02x".format(it) }
        val row = JSONObject().apply {
            put("event_id", UUID.randomUUID().toString())
            put("measured_at", now)
            put("device_id", deviceId)
            put("latitude", loc.latitude)
            put("longitude", loc.longitude)
            put("accuracy_m", loc.accuracy.toDouble())
            put("snr", snr)
            put("rssi", rssi)
            put("packet_hash", packetHash)
            put("source", "android-meshcore-ble")
        }
        worker.execute {
            db.enqueue(row)
            log("RX enregistré : SNR $snr dB, RSSI $rssi dBm")
            refreshCount()
            sync()
        }
    }
    private fun log(msg: String) = runOnUiThread { if (::status.isInitialized) status.text = msg }
    private fun refreshCount() = runOnUiThread { if (::counts.isInitialized) counts.text = "Mesures en attente : ${db.count()}" }
    private fun stopScan() {
        if (!scanning) return
        scanning = false
        try { bluetooth.bluetoothLeScanner?.stopScan(scan) } catch (_: Exception) {}
    }
    private fun connect() {
        if (Build.VERSION.SDK_INT >= 31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT), 12); return
        }
        stopScan()
        try {
            scanning = true
            val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(svc)).build()
            bluetooth.bluetoothLeScanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scan)
            log("Recherche du compagnon MeshCore…")
            main.postDelayed({ if (scanning) { stopScan(); log("Aucun compagnon détecté, réessayer") } }, 18000)
        } catch (e: Exception) { scanning = false; log("Scan : ${e.message}") }
    }
    private val listener = LocationListener { p -> location = p }
    private fun startGps() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 13); return
        }
        try {
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (lm.isProviderEnabled(provider)) {
                    lm.getLastKnownLocation(provider)?.let { old -> if (location == null || old.time > location!!.time) location = old }
                    lm.requestLocationUpdates(provider, 3000L, 3f, listener, Looper.getMainLooper())
                }
            }
            log("GPS actif")
        } catch (e: Exception) { log("GPS : ${e.message}") }
    }
    private fun sync() {
        val url = prefs.getString("url", "")!!.trim().trimEnd('/')
        val secret = prefs.getString("token", "")!!.trim()
        if (!url.startsWith("https://") || secret.isBlank()) return
        val rows = db.next(50)
        if (rows.isEmpty()) return
        try {
            val json = JSONObject().put("measurements", JSONArray().apply { rows.forEach { put(JSONObject(it.second)) } })
            val conn = (URL("$url/v1/measurements").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 15000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $secret")
            }
            try {
                conn.outputStream.use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode in 200..299) {
                    val response = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val accepted = response.optInt("accepted", -1)
                    val duplicates = response.optInt("duplicates", -1)
                    if (accepted >= 0 && duplicates >= 0 && accepted + duplicates == rows.size) {
                        db.delete(rows.map { it.first })
                        log("Synchronisé : ${rows.size} mesures")
                    } else log("Réponse serveur non confirmée, mesures conservées")
                } else log("HTTPS ${conn.responseCode}, mesures conservées")
            } finally { conn.disconnect() }
        } catch (e: Exception) { log("Hors ligne : mesures conservées (${e.javaClass.simpleName})") }
        refreshCount()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = QueueDb(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32,40,32,32) }
        val title = TextView(this).apply { text = "ProBreizh LoRa Bridge"; textSize = 23f }
        root.addView(title)
        status = TextView(this).apply { text = "Prêt — démarrer le GPS et connecter MeshCore"; textSize = 16f }
        root.addView(status)
        counts = TextView(this).apply { text = "Mesures en attente : 0"; textSize = 17f }
        root.addView(counts)
        root.addView(Button(this).apply { text = "1. Démarrer le GPS"; setOnClickListener { startGps() } })
        root.addView(Button(this).apply { text = "2. Connecter le compagnon BLE"; setOnClickListener { connect() } })
        root.addView(TextView(this).apply { text = "URL HTTPS de l'API (sans /v1/measurements)" })
        endpoint = EditText(this).apply { setSingleLine(true); hint = "https://bridge.example.fr"; setText(prefs.getString("url","")) }
        root.addView(endpoint)
        root.addView(TextView(this).apply { text = "Jeton Bearer API (stocké uniquement sur ce téléphone)" })
        token = EditText(this).apply { setSingleLine(true); inputType = 129; setText(prefs.getString("token","")) }
        root.addView(token)
        root.addView(Button(this).apply { text = "3. Enregistrer et synchroniser"; setOnClickListener {
            prefs.edit().putString("url",endpoint.text.toString()).putString("token",token.text.toString()).apply()
            worker.execute { sync() }
        } })
        root.addView(TextView(this).apply { text = "La collecte fonctionne uniquement lorsque cette application reste ouverte. Le mode arrière-plan sera ajouté après validation BLE. MeshCore classique/Open doit être déconnecté du compagnon."; textSize = 13f })
        setContentView(ScrollView(this).apply { addView(root) })
        worker.execute { refreshCount() }
        main.post(object : Runnable {
            override fun run() {
                if (!isFinishing && !isDestroyed) {
                    worker.execute { sync() }
                    main.postDelayed(this, 30000)
                }
            }
        })
    }
    override fun onDestroy() {
        stopScan()
        try { lm.removeUpdates(listener) } catch (_: Exception) {}
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        super.onDestroy()
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            if (requestCode == 12) connect() else if (requestCode == 13) startGps()
        } else log("Autorisation refusée")
    }
    class QueueDb(ctx: Context) : SQLiteOpenHelper(ctx, "pending_coverage.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) { db.execSQL("CREATE TABLE queue (id TEXT PRIMARY KEY, payload TEXT NOT NULL)") }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        fun enqueue(json: JSONObject) { writableDatabase.insertOrThrow("queue", null, ContentValues().apply { put("id", json.getString("event_id")); put("payload",json.toString()) }) }
        fun count(): Int = readableDatabase.rawQuery("SELECT count(*) FROM queue",null).use { it.moveToFirst(); it.getInt(0) }
        fun next(n: Int): List<Pair<String,String>> = readableDatabase.rawQuery("SELECT id,payload FROM queue ORDER BY rowid LIMIT ?",arrayOf(n.toString())).use { c ->
            val list = mutableListOf<Pair<String,String>>(); while(c.moveToNext()) list.add(c.getString(0) to c.getString(1)); list
        }
        fun delete(ids: List<String>) { writableDatabase.beginTransaction(); try { ids.forEach { writableDatabase.delete("queue","id=?",arrayOf(it)) }; writableDatabase.setTransactionSuccessful() } finally { writableDatabase.endTransaction() } }
    }
}
