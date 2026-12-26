import { requireOptionalNativeModule } from "expo-modules-core";
import { Platform } from "react-native";

import { syncServiceConfig } from "@/src/printer/printService";
import { storage } from "@/src/utils/storage";

// ESC/POS direct printing over the network (raw TCP, port 9100) or USB, without print dialog.
// The same settings are pushed to the background service (PrintService.kt).
export type EscType = "" | "net" | "usb" | "suntek";
export type EscConfig = { type: EscType; host: string; port: number; vid: number; pid: number; usbName: string; cols: number };
export type UsbDevice = { name: string; vendorId: number; productId: number; printer: boolean; granted: boolean };

type Line = { text: string; size: number; bold: boolean; align: "left" | "center" | "right" };
type Native = {
  printNet?(host: string, port: number, lines: Line[], scale: number): Promise<boolean>;
  printUsb?(vid: number, pid: number, lines: Line[], scale: number): Promise<boolean>;
  printSuntek?(lines: Line[], fontPx: number): Promise<boolean>;
  suntekDisplay?(lines: string[]): Promise<boolean>;
  suntekDisplayInfo?(): Promise<string>;
  listUsb?(): Promise<UsbDevice[]>;
  requestUsbPermission?(vid: number, pid: number): Promise<boolean>;
};
const native = Platform.OS === "android" ? requireOptionalNativeModule<Native>("KtpPrinter") : null;
export const escposSupported = !!native?.printNet;

const KEY = "escpos_config";
const DEFAULT: EscConfig = { type: "", host: "", port: 9100, vid: 0, pid: 0, usbName: "", cols: 32 };
let cfg: EscConfig = { ...DEFAULT };

function push() {
  syncServiceConfig({
    escType: cfg.type,
    escHost: cfg.host,
    escPort: cfg.port,
    escVid: cfg.vid,
    escPid: cfg.pid,
    escCols: cfg.cols,
  });
}

storage.getItem<string>(KEY, "").then((raw) => {
  try {
    if (raw) cfg = { ...DEFAULT, ...(JSON.parse(raw) as Partial<EscConfig>) };
  } catch {
    // corrupt value → off
  }
  push();
});

export const getEscConfig = () => cfg;
export const escReady = () =>
  escposSupported && ((cfg.type === "net" && !!cfg.host) || (cfg.type === "usb" && cfg.vid > 0 && cfg.pid > 0) || (cfg.type === "suntek" && !!native?.printSuntek));

export async function setEscConfig(next: Partial<EscConfig>) {
  cfg = { ...cfg, ...next };
  push();
  await storage.setItem(KEY, JSON.stringify(cfg));
}

export async function listUsb(): Promise<UsbDevice[]> {
  return (await native?.listUsb?.().catch(() => [])) ?? [];
}

export async function requestUsbPermission(vid: number, pid: number): Promise<boolean> {
  return (await native?.requestUsbPermission?.(vid, pid).catch(() => false)) ?? false;
}

/** Print on the SUNTEK SM1 built-in printer (bitmap, like the KT-V520). Returns "" on success, else the error. */
export async function printOnSuntek(lines: Line[], fontPx: number): Promise<string> {
  try {
    await native?.printSuntek?.(lines, fontPx);
    return "";
  } catch (e) {
    return e instanceof Error ? e.message : String(e);
  }
}

/** Print on the configured ESC/POS printer. Returns "" on success, else the error. */
export async function printOnEscPos(lines: Line[], scale: number): Promise<string> {
  try {
    if (cfg.type === "net") await native?.printNet?.(cfg.host, cfg.port, lines, scale);
    else if (cfg.type === "usb") await native?.printUsb?.(cfg.vid, cfg.pid, lines, scale);
    else return "Geen ESC/POS printer ingesteld";
    return "";
  } catch (e) {
    return e instanceof Error ? e.message : String(e);
  }
}

/** Customer display (second screen) of the SUNTEK SM1. An empty list clears it. No-op on other printer types. */
export async function showCustomerDisplay(lines: string[]): Promise<string> {
  if (cfg.type !== "suntek" || !native?.suntekDisplay) return "";
  try {
    await native.suntekDisplay(lines.slice(0, 4).map((l) => String(l).slice(0, 40)));
    return "";
  } catch (e) {
    return e instanceof Error ? e.message : String(e);
  }
}

export async function customerDisplayInfo(): Promise<string> {
  try {
    return (await native?.suntekDisplayInfo?.()) ?? "";
  } catch (e) {
    return e instanceof Error ? e.message : String(e);
  }
}
