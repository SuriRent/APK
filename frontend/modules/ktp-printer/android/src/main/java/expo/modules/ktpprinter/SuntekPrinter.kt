package expo.modules.ktpprinter

import com.pos.devices.Printer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Built-in printer of the SUNTEK SM6 (printerlib.jar). Prints bitmaps like the KT-V520 path. */
object SuntekPrinter {
  fun available(): Boolean = try {
    Printer.DLL_PrnInit()
    true
  } catch (e: Throwable) {
    false
  }

  /** Throws on failure. */
  @Synchronized
  fun print(lines: List<Map<String, Any?>>, fontPx: Int) {
    try {
      check(Printer.DLL_PrnInit() == 0) { "SM6 printer niet beschikbaar" }
      val st = Printer.DLL_PrnGetStatus(0)
      if (st == Printer.PRINTER_RESULT_NO_PAPER) error("Geen papier")
      Printer.DLL_PrnStartCaching()
      ktpBitmaps(lines, fontPx).forEach { Printer.DLL_PrnBmp(it) }
      Printer.DLL_PrnFeed(40)
      val latch = CountDownLatch(1)
      var code = -1
      Printer.DLL_PrnStart(object : Printer.PrintCallback<Int> {
        override fun onResult(t: Int) {
          code = t
          latch.countDown()
        }
      })
      check(latch.await(30, TimeUnit.SECONDS)) { "SM6 printer reageert niet" }
      check(code == Printer.PRINTER_RESULT_OK) { if (code == Printer.PRINTER_RESULT_NO_PAPER) "Geen papier" else "SM6 printfout $code" }
    } catch (e: UnsatisfiedLinkError) {
      throw IllegalStateException("SM6 printerbibliotheek niet beschikbaar op dit toestel")
    } catch (e: NoClassDefFoundError) {
      throw IllegalStateException("SM6 printerbibliotheek niet beschikbaar op dit toestel")
    }
  }
}
