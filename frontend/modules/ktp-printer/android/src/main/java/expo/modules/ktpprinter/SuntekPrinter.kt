package expo.modules.ktpprinter

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.IBinder
import com.szanfu.sdk.api.ISdkServiceManager
import com.szanfu.sdk.api.constant.ServiceID
import com.szanfu.sdk.api.printer.IPrinterBinderService
import com.szanfu.sdk.api.printer.IPrinterCallback
import com.szanfu.sdk.api.system.ISystemBinderService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val SM1_PACKAGE = "com.szanfu.sdk.service"
private const val SM1_ACTION = "com.szanfu.sdk.service.SDK_SERVICE"
private const val SM1_MAX_BITS = 384

/**
 * SUNTEK SM1: built-in thermal printer + secondary (customer) LCD via the SUNTEK SDK service
 * (AIDL, package com.szanfu.sdk.service). Receipts are printed as bitmaps, like the KT-V520 path.
 */
object SuntekPrinter {
  @Volatile private var manager: ISdkServiceManager? = null
  private var conn: ServiceConnection? = null
  private var lcdReady = false
  private var lcdW = 0
  private var lcdH = 0
  private var lcdType = 0

  @Synchronized
  private fun connect(ctx: Context): ISdkServiceManager {
    manager?.let { if (it.asBinder().isBinderAlive) return it }
    val latch = CountDownLatch(1)
    val c = object : ServiceConnection {
      override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
        manager = ISdkServiceManager.Stub.asInterface(service)
        latch.countDown()
      }

      override fun onServiceDisconnected(name: ComponentName?) {
        manager = null
        lcdReady = false
      }
    }
    val intent = Intent().setPackage(SM1_PACKAGE).setAction(SM1_ACTION)
    val ok = ctx.applicationContext.bindService(intent, c, Context.BIND_AUTO_CREATE or Context.BIND_NOT_FOREGROUND)
    check(ok) { "SUNTEK SM1 service niet gevonden (geen SM1 toestel?)" }
    check(latch.await(5, TimeUnit.SECONDS)) { "SUNTEK SM1 service reageert niet" }
    conn = c
    return manager ?: error("SUNTEK SM1 service niet verbonden")
  }

  fun available(ctx: Context): Boolean = try {
    connect(ctx)
    true
  } catch (e: Throwable) {
    false
  }

  // 1 bit per pixel, MSB first, dark = 1 (as in the SUNTEK sample PrintUtil).
  private fun toBits(bm: Bitmap): Pair<ByteArray, Int> {
    val w = minOf(bm.width, SM1_MAX_BITS)
    val bitW = (w + 7) / 8 * 8
    val pitch = bitW / 8
    val h = bm.height
    val out = ByteArray(pitch * h)
    val px = IntArray(w * h)
    bm.getPixels(px, 0, w, 0, 0, w, h)
    for (y in 0 until h) for (x in 0 until w) {
      if ((px[y * w + x] and 0xFF) < 128) out[y * pitch + x / 8] = (out[y * pitch + x / 8].toInt() or (0x80 shr (x % 8))).toByte()
    }
    return out to bitW
  }

  private fun printChunk(p: IPrinterBinderService, bm: Bitmap) {
    val (data, bitW) = toBits(bm)
    val latch = CountDownLatch(1)
    var code = -1
    var msg = ""
    p.printBitmap(0, data, bitW, bm.height, object : IPrinterCallback.Stub() {
      override fun onResult(errorCode: Int, errorMsg: String?, subErrorCode: Int) {
        code = errorCode
        msg = errorMsg ?: ""
        latch.countDown()
      }
    })
    check(latch.await(30, TimeUnit.SECONDS)) { "SM1 printer reageert niet" }
    check(code == 0) { "SM1 printfout $code $msg".trim() }
  }

  /** Throws on failure. */
  @Synchronized
  fun print(ctx: Context, lines: List<Map<String, Any?>>, fontPx: Int) {
    val p = IPrinterBinderService.Stub.asInterface(connect(ctx).getService(ServiceID.SERVICE_ID_PRINTER))
      ?: error("SM1 printer niet beschikbaar")
    val st = p.dalThermalPrintGetStatus()
    check(st == 0) { "SM1 printer niet gereed (status $st, papier op?)" }
    val bitmaps = ktpBitmaps(lines, fontPx)
    bitmaps.forEachIndexed { i, bm -> printChunk(p, if (i == bitmaps.lastIndex) pad(bm, 40) else bm) }
  }

  private fun pad(bm: Bitmap, extra: Int): Bitmap {
    val out = Bitmap.createBitmap(bm.width, bm.height + extra, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    c.drawColor(Color.WHITE)
    c.drawBitmap(bm, 0f, 0f, null)
    return out
  }

  // ---- Second screen (customer display) ----

  private fun system(ctx: Context): ISystemBinderService =
    ISystemBinderService.Stub.asInterface(connect(ctx).getService(ServiceID.SERVICE_ID_SYSTEM)) ?: error("SM1 systeemservice niet beschikbaar")

  private fun initLcd(s: ISystemBinderService) {
    if (lcdReady) return
    check(s.lcdInit() == 0) { "SM1 2e scherm niet beschikbaar" }
    val w = IntArray(1)
    val h = IntArray(1)
    val t = IntArray(1)
    check(s.lcdGetDevLcdStatus(w, h, t) == 0) { "SM1 2e scherm status onbekend" }
    lcdW = w[0]
    lcdH = h[0]
    lcdType = t[0]
    lcdReady = true
  }

  /** Info about the second screen: "WxH:type" (type 1 = mono, 2 = colour). */
  @Synchronized
  fun lcdInfo(ctx: Context): String {
    initLcd(system(ctx))
    return "${lcdW}x$lcdH:$lcdType"
  }

  /** Shows centred text lines on the second screen. An empty list clears it. */
  @Synchronized
  fun lcdShow(ctx: Context, lines: List<String>) {
    val s = system(ctx)
    initLcd(s)
    val mono = lcdType == 1
    if (lines.isEmpty()) {
      s.lcdClearScreen(if (mono) 0x0000 else 0xFFFF)
      s.lcdRefreshScreen()
      return
    }
    // Rendered as a bitmap so any text (accents, long amounts) fits the panel.
    val bm = Bitmap.createBitmap(lcdW, lcdH, Bitmap.Config.ARGB_8888)
    val c = Canvas(bm)
    c.drawColor(Color.WHITE)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textAlign = Paint.Align.CENTER
      isFakeBoldText = true
    }
    val slot = lcdH.toFloat() / lines.size
    lines.forEachIndexed { i, t ->
      var size = slot * 0.7f
      paint.textSize = size
      while (paint.measureText(t) > lcdW - 6 && size > 8f) {
        size -= 1f
        paint.textSize = size
      }
      c.drawText(t, lcdW / 2f, slot * i + slot / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
    }
    val res = if (mono) {
      val (data, _) = toBits(bm)
      s.lcdDrawPicture(0, 0, data, data.size, lcdW, lcdH)
    } else {
      val px = IntArray(lcdW * lcdH)
      bm.getPixels(px, 0, lcdW, 0, 0, lcdW, lcdH)
      val rgb = ByteArray(px.size * 2)
      px.forEachIndexed { i, v ->
        val v565 = (((v shr 16) and 0xF8) shl 8) or (((v shr 8) and 0xFC) shl 3) or ((v and 0xFF) shr 3)
        rgb[i * 2] = v565.toByte()
        rgb[i * 2 + 1] = (v565 shr 8).toByte()
      }
      s.lcdDrawPicture(0, 0, rgb, rgb.size, lcdW, lcdH)
    }
    check(res == 0) { "SM1 2e scherm fout $res" }
    s.lcdRefreshScreen()
  }
}
