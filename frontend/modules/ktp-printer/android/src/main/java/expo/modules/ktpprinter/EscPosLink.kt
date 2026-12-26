package expo.modules.ktpprinter

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** ESC/POS over the network (raw TCP, usually port 9100). Same bytes as BtEscPos. */
internal object NetEscPos {
  fun print(host: String, port: Int, data: ByteArray) {
    if (host.isBlank()) throw IllegalStateException("Geen printeradres ingesteld")
    val socket = Socket()
    try {
      socket.connect(InetSocketAddress(host.trim(), port), 5000)
      socket.soTimeout = 10000
      socket.getOutputStream().write(data)
      socket.getOutputStream().flush()
      Thread.sleep((300L + data.size / 4).coerceAtMost(3000L))
    } catch (e: IOException) {
      throw IOException("Netwerkprinter $host:$port niet bereikbaar: ${e.message}", e)
    } finally {
      try {
        socket.close()
      } catch (e: IOException) {
        // ignore
      }
    }
  }
}

/** ESC/POS over USB host (printer class interface, bulk OUT endpoint). */
internal object UsbEscPos {
  private const val ACTION = "expo.modules.ktpprinter.USB_PERMISSION"

  private fun manager(ctx: Context) = ctx.getSystemService(Context.USB_SERVICE) as UsbManager

  private fun isPrinter(d: UsbDevice): Boolean =
    (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_PRINTER }

  fun list(ctx: Context): List<Map<String, Any?>> =
    manager(ctx).deviceList.values.map {
      mapOf(
        "name" to (it.productName ?: it.deviceName),
        "vendorId" to it.vendorId,
        "productId" to it.productId,
        "printer" to isPrinter(it),
        "granted" to manager(ctx).hasPermission(it),
      )
    }.sortedByDescending { it["printer"] as Boolean }

  private fun find(ctx: Context, vid: Int, pid: Int): UsbDevice =
    manager(ctx).deviceList.values.firstOrNull { it.vendorId == vid && it.productId == pid }
      ?: throw IOException("USB printer niet aangesloten")

  /** Shows the Android permission prompt; true when granted. */
  fun requestPermission(ctx: Context, vid: Int, pid: Int): Boolean {
    val m = manager(ctx)
    val d = find(ctx, vid, pid)
    if (m.hasPermission(d)) return true
    val latch = CountDownLatch(1)
    var ok = false
    val rcv = object : BroadcastReceiver() {
      override fun onReceive(c: Context, i: Intent) {
        ok = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
        latch.countDown()
      }
    }
    val filter = IntentFilter(ACTION)
    if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(rcv, filter, Context.RECEIVER_NOT_EXPORTED) else ctx.registerReceiver(rcv, filter)
    try {
      val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
      m.requestPermission(d, PendingIntent.getBroadcast(ctx, 0, Intent(ACTION).setPackage(ctx.packageName), flags))
      latch.await(60, TimeUnit.SECONDS)
    } finally {
      try {
        ctx.unregisterReceiver(rcv)
      } catch (e: Exception) {
        // ignore
      }
    }
    return ok
  }

  fun print(ctx: Context, vid: Int, pid: Int, data: ByteArray) {
    val m = manager(ctx)
    val d = find(ctx, vid, pid)
    if (!m.hasPermission(d)) throw IOException("Geen USB-toestemming: open de app en kies de printer opnieuw in de instellingen")
    var iface: android.hardware.usb.UsbInterface? = null
    var ep: android.hardware.usb.UsbEndpoint? = null
    for (n in 0 until d.interfaceCount) {
      val i = d.getInterface(n)
      val out = (0 until i.endpointCount).map { i.getEndpoint(it) }
        .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
      if (out != null && (iface == null || i.interfaceClass == UsbConstants.USB_CLASS_PRINTER)) {
        iface = i
        ep = out
        if (i.interfaceClass == UsbConstants.USB_CLASS_PRINTER) break
      }
    }
    if (iface == null || ep == null) throw IOException("Geen USB-printer-interface gevonden op dit apparaat")
    val conn = m.openDevice(d) ?: throw IOException("USB printer openen mislukt")
    try {
      if (!conn.claimInterface(iface, true)) throw IOException("USB printer is in gebruik door een ander programma")
      var off = 0
      while (off < data.size) {
        val n = minOf(16384, data.size - off)
        val chunk = data.copyOfRange(off, off + n)
        val r = conn.bulkTransfer(ep, chunk, n, 5000)
        if (r <= 0) throw IOException("USB schrijven mislukt")
        off += r.coerceAtMost(n)
      }
      Thread.sleep((300L + data.size / 4).coerceAtMost(3000L))
      conn.releaseInterface(iface)
    } finally {
      conn.close()
    }
  }
}
