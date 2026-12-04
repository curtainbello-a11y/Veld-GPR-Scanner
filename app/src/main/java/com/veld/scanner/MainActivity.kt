
package com.veld.scanner

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max

class MainActivity : Activity() {

    private val adapter: BluetoothAdapter? =
        BluetoothAdapter.getDefaultAdapter()

    private var socket: BluetoothSocket? = null
    private var readerThread: Thread? = null

    private val samples = mutableListOf<Float>()
    private val grid = MutableList(100) { 0f }

    private var baseline = 0f
    private var pointCount = 0

    private lateinit var status: TextView
    private lateinit var valueText: TextView
    private lateinit var chart: ChartView
    private lateinit var map: MapView

    private val sppUUID = UUID.fromString(
        "00001101-0000-1000-8000-00805F9B34FB"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(Color.rgb(12, 25, 48))
        }

        fun addButton(label: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                text = label
                setOnClickListener { action() }
            })
        }

        root.addView(TextView(this).apply {
            text = "VELD GPR SCANNER"
            textSize = 23f
            setTextColor(Color.rgb(230, 190, 90))
            gravity = Gravity.CENTER
            setPadding(5, 12, 5, 12)
        })

        status = TextView(this).apply {
            text = "وضعیت: قطع ارتباط"
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        root.addView(status)

        addButton("اتصال به AMA Scanner") {
            connectBluetooth()
        }

        addButton("تنظیم خط مبنا") {
            if (samples.isNotEmpty()) {
                baseline = samples.last()
                Toast.makeText(
                    this, "خط مبنا تنظیم شد", Toast.LENGTH_SHORT
                ).show()
                chart.invalidate()
                map.invalidate()
            }
        }

        addButton("ثبت نقطه در نقشه") {
            if (samples.isNotEmpty() && pointCount < 100) {
                grid[pointCount] = abs(samples.last() - baseline)
                pointCount++
                map.invalidate()
            } else if (pointCount >= 100) {
                Toast.makeText(
                    this, "نقشه پر شده است", Toast.LENGTH_SHORT
                ).show()
            }
        }

        addButton("نقشه جدید") {
            grid.fill(0f)
            pointCount = 0
            map.invalidate()
        }

        addButton("پاک کردن داده‌ها") {
            samples.clear()
            grid.fill(0f)
            pointCount = 0
            baseline = 0f
            valueText.text = "داده دریافتی: ---"
            chart.invalidate()
            map.invalidate()
        }

        valueText = TextView(this).apply {
            text = "داده دریافتی: ---"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(4, 12, 4, 12)
        }
        root.addView(valueText)

        root.addView(TextView(this).apply {
            text = "نمودار زنده"
            textSize = 18f
            setTextColor(Color.rgb(230, 190, 90))
        })

        chart = ChartView()
        root.addView(chart, LinearLayout.LayoutParams(-1, 190))

        root.addView(TextView(this).apply {
            text = "نقشه رنگی ۱۰ × ۱۰"
            textSize = 18f
            setTextColor(Color.rgb(230, 190, 90))
        })

        map = MapView()
        root.addView(map, LinearLayout.LayoutParams(-1, 300))

        setContentView(ScrollView(this).apply {
            addView(root)
        })
    }

    private fun connectBluetooth() {
        if (adapter == null) {
            status.text = "بلوتوث در این گوشی موجود نیست"
            return
        }

        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 10
            )
            return
        }

        try {
            val devices = adapter.bondedDevices.toList()

            if (devices.isEmpty()) {
                status.text = "ابتدا AMA Scanner را در تنظیمات گوشی جفت کنید"
                return
            }

            val names = devices.map {
                "${it.name ?: "Bluetooth"} - ${it.address}"
            }

            AlertDialog.Builder(this)
                .setTitle("انتخاب دستگاه بلوتوث")
                .setItems(names.toTypedArray()) { _, which ->
                    connectDevice(devices[which])
                }
                .show()

        } catch (e: Exception) {
            status.text = "خطا: ${e.message}"
        }
    }

    private fun connectDevice(device: BluetoothDevice) {
        status.text = "در حال اتصال به ${device.name}..."

        thread {
            var connectedSocket: BluetoothSocket? = null
            var firstError = "نامشخص"

            try {
                adapter?.cancelDiscovery()

                try {
                    val secureSocket =
                        device.createRfcommSocketToServiceRecord(sppUUID)
                    secureSocket.connect()
                    connectedSocket = secureSocket

                } catch (e: Exception) {
                    firstError = e.message ?: "خطای اتصال امن"

                    try {
                        val insecureSocket =
                            device.createInsecureRfcommSocketToServiceRecord(
                                sppUUID
                            )
                        insecureSocket.connect()
                        connectedSocket = insecureSocket

                    } catch (secondError: Exception) {
                        throw Exception(
                            "اتصال امن: $firstError | اتصال دوم: " +
                                (secondError.message ?: "ناموفق")
                        )
                    }
                }

                socket = connectedSocket

                runOnUiThread {
                    status.text = "متصل به ${device.name}"
                }

                connectedSocket?.let {
                    readData(it)
                }

            } catch (e: Exception) {
                try {
                    connectedSocket?.close()
                } catch (_: Exception) {}

                socket = null

                runOnUiThread {
                    status.text = "خطای اتصال: ${e.message}"
                }
            }
        }
    }

    private fun readData(btSocket: BluetoothSocket) {
        readerThread = thread {
            try {
                val reader = BufferedReader(
                    InputStreamReader(btSocket.inputStream)
                )

                while (!Thread.currentThread().isInterrupted) {
                    val line = reader.readLine() ?: break
                    val match = Regex("-?\\d+(\\.\\d+)?").find(line)
                    val number = match?.value?.toFloatOrNull()

                    if (number != null) {
                        runOnUiThread {
                            samples.add(number)

                            if (samples.size > 200) {
                                samples.removeAt(0)
                            }

                            valueText.text = "داده دریافتی: $number"
                            chart.invalidate()
                            map.invalidate()
                        }
                    }
                }

                runOnUiThread {
                    status.text = "ارتباط قطع شد"
                }

            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "خطای دریافت داده: ${e.message}"
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        readerThread?.interrupt()

        try {
            socket?.close()
        } catch (_: Exception) {}
    }

    inner class ChartView : View(this@MainActivity) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(Color.rgb(20, 38, 65))

            paint.color = Color.GRAY
            paint.strokeWidth = 1f

            for (i in 1..4) {
                val y = height * i / 5f
                canvas.drawLine(0f, y, width.toFloat(), y, paint)
            }

            if (samples.size < 2) return

            val low = samples.minOrNull() ?: 0f
            val high = samples.maxOrNull() ?: 1f
            val range = max(high - low, 1f)

            paint.color = Color.rgb(255, 190, 55)
            paint.strokeWidth = 4f
            paint.style = Paint.Style.STROKE

            val path = android.graphics.Path()

            samples.forEachIndexed { index, value ->
                val x = index * width.toFloat() /
                    (samples.size - 1).coerceAtLeast(1)

                val y = height -
                    ((value - low) / range * height * 0.85f) - 10f

                if (index == 0) path.moveTo(x, y)
                else path.lineTo(x, y)
            }

            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
        }
    }

    inner class MapView : View(this@MainActivity) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(Color.rgb(12, 25, 48))

            val cell = minOf(width / 10f, height / 10f)
            val maxValue = max(grid.maxOrNull() ?: 0f, 1f)

            for (i in 0 until 100) {
                val row = i / 10
                val col = i % 10
                val ratio = (grid[i] / maxValue).coerceIn(0f, 1f)

                paint.color = when {
                    i >= pointCount -> Color.DKGRAY
                    ratio < 0.25f -> Color.BLUE
                    ratio < 0.50f -> Color.GREEN
                    ratio < 0.75f -> Color.YELLOW
                    else -> Color.RED
                }

                val left = col * cell + 2
                val top = row * cell + 2

                canvas.drawRect(
                    left, top,
                    left + cell - 4,
                    top + cell - 4,
                    paint
                )
            }
        }
    }
}
