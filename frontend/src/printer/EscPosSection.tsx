import { useCallback, useEffect, useState } from "react";
import { ActivityIndicator, Pressable, Text, TextInput, View } from "react-native";

import {
  EscType,
  UsbDevice,
  escposSupported,
  getEscConfig,
  listUsb,
  requestUsbPermission,
  setEscConfig,
  showCustomerDisplay,
  customerDisplayInfo,
} from "@/src/printer/escpos";
import { testEscPosPrint } from "@/src/printer/receipt";
import { makeStyles } from "@/src/theme";

const TYPES: { key: EscType; label: string }[] = [
  { key: "", label: "Uit" },
  { key: "net", label: "Netwerk" },
  { key: "usb", label: "USB" },
  { key: "suntek", label: "SUNTEK SM1" },
];
const WIDTHS = [
  { cols: 32, label: "58 mm" },
  { cols: 48, label: "80 mm" },
];

/** Settings: ESC/POS printer over network (TCP 9100) or USB. Prints directly, also with the app closed. */
export function EscPosSection() {
  const styles = useStyles();
  const [cfg, setCfg] = useState(getEscConfig());
  const [host, setHost] = useState(cfg.host);
  const [port, setPort] = useState(String(cfg.port));
  const [usb, setUsb] = useState<UsbDevice[]>([]);
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState("");

  const save = useCallback(async (next: Partial<ReturnType<typeof getEscConfig>>) => {
    await setEscConfig(next);
    setCfg({ ...getEscConfig() });
  }, []);

  const scanUsb = useCallback(async () => {
    setUsb(await listUsb());
  }, []);
  useEffect(() => {
    if (cfg.type === "usb") scanUsb();
  }, [cfg.type, scanUsb]);

  const chooseUsb = async (d: UsbDevice) => {
    setBusy(true);
    const ok = await requestUsbPermission(d.vendorId, d.productId);
    await save({ vid: d.vendorId, pid: d.productId, usbName: d.name });
    await scanUsb();
    setBusy(false);
    setMsg(ok ? `${d.name} is gekozen.` : "Geen USB-toestemming gegeven. Tik opnieuw en kies Toestaan.");
  };

  const test = async () => {
    setBusy(true);
    const err = await testEscPosPrint();
    setBusy(false);
    setMsg(err ? `Testbon mislukt: ${err}` : "Testbon verzonden.");
  };

  const testDisplay = async () => {
    setBusy(true);
    const err = await showCustomerDisplay(["SuriRent", "Test 2e scherm"]);
    const info = err ? "" : await customerDisplayInfo();
    setBusy(false);
    setMsg(err ? `2e scherm mislukt: ${err}` : `2e scherm getoond (${info}).`);
  };

  if (!escposSupported) return <Text style={styles.hint}>ESC/POS is niet beschikbaar in deze app-build.</Text>;

  return (
    <View style={styles.box} testID="esc-section">
      <Text style={styles.label}>ESC/POS printer (gaat voor de KT-V520 en Bluetooth)</Text>
      <View style={styles.row}>
        {TYPES.map((t) => (
          <Pressable key={t.key} style={[styles.btn, cfg.type === t.key && styles.btnActive]} onPress={() => save({ type: t.key })} testID={`esc-type-${t.key || "off"}`}>
            <Text style={styles.btnText}>{t.label}</Text>
          </Pressable>
        ))}
      </View>
      {cfg.type !== "" && cfg.type !== "suntek" && (
        <>
          <Text style={styles.label}>Papierbreedte</Text>
          <View style={styles.row}>
            {WIDTHS.map((w) => (
              <Pressable key={w.cols} style={[styles.btn, cfg.cols === w.cols && styles.btnActive]} onPress={() => save({ cols: w.cols })}>
                <Text style={styles.btnText}>{w.label}</Text>
              </Pressable>
            ))}
          </View>
        </>
      )}
      {cfg.type === "net" && (
        <>
          <Text style={styles.label}>IP-adres van de printer</Text>
          <TextInput
            style={styles.input}
            value={host}
            onChangeText={setHost}
            onEndEditing={() => save({ host: host.trim() })}
            placeholder="bijv. 192.168.1.50"
            autoCapitalize="none"
            autoCorrect={false}
            keyboardType="numbers-and-punctuation"
            testID="esc-host"
          />
          <Text style={styles.label}>Poort (meestal 9100)</Text>
          <TextInput
            style={styles.input}
            value={port}
            onChangeText={setPort}
            onEndEditing={() => save({ port: Number(port) > 0 ? Number(port) : 9100 })}
            keyboardType="number-pad"
            testID="esc-port"
          />
        </>
      )}
      {cfg.type === "usb" && (
        <>
          <Text style={styles.value}>{cfg.vid ? `Gekozen: ${cfg.usbName}` : "Geen USB printer gekozen"}</Text>
          <Pressable style={styles.btn} onPress={scanUsb}>
            <Text style={styles.btnText}>USB apparaten zoeken</Text>
          </Pressable>
          {usb.map((d) => (
            <Pressable key={`${d.vendorId}:${d.productId}`} style={[styles.device, cfg.vid === d.vendorId && cfg.pid === d.productId && styles.btnActive]} onPress={() => chooseUsb(d)} disabled={busy}>
              <Text style={styles.deviceName}>{d.name}</Text>
              <Text style={styles.deviceSub}>
                {d.printer ? "printer" : "apparaat"}
                {d.granted ? " · toegestaan" : ""}
              </Text>
            </Pressable>
          ))}
          {!usb.length && <Text style={styles.hint}>Sluit de printer met een USB-kabel (OTG) aan en tik op zoeken.</Text>}
        </>
      )}
      {cfg.type !== "" && (
        <View style={styles.row}>
          <Pressable style={styles.btn} onPress={test} disabled={busy} testID="esc-test">
            <Text style={styles.btnText}>Testbon</Text>
          </Pressable>
          {busy && <ActivityIndicator />}
        </View>
      )}
      {!!msg && <Text style={styles.msg}>{msg}</Text>}
      <Text style={styles.hint}>Gaat de bon naar deze printer niet goed, dan wordt automatisch de KT-V520 of Bluetooth gebruikt.</Text>
    </View>
  );
}

const useStyles = makeStyles((colors) => ({
  box: { gap: 8 },
  label: { color: colors.muted, fontSize: 13, fontWeight: "600" },
  value: { color: colors.onSurface, fontSize: 14 },
  row: { flexDirection: "row", flexWrap: "wrap", alignItems: "center", gap: 8 },
  btn: { minHeight: 44, justifyContent: "center", alignSelf: "flex-start", paddingHorizontal: 14, borderRadius: 10, backgroundColor: colors.surfaceSecondary, borderWidth: 1, borderColor: colors.border },
  btnActive: { borderColor: colors.brandPrimary },
  btnText: { color: colors.onSurface, fontWeight: "600", fontSize: 14 },
  input: { minHeight: 44, paddingHorizontal: 12, borderRadius: 10, borderWidth: 1, borderColor: colors.border, color: colors.onSurface, backgroundColor: colors.surfaceTertiary },
  msg: { color: colors.onSurface, fontSize: 13, backgroundColor: colors.surfaceSecondary, padding: 10, borderRadius: 10 },
  hint: { color: colors.muted, fontSize: 12 },
  device: { minHeight: 52, justifyContent: "center", paddingHorizontal: 14, paddingVertical: 8, borderRadius: 10, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.surfaceTertiary },
  deviceName: { color: colors.onSurface, fontSize: 15, fontWeight: "600" },
  deviceSub: { color: colors.muted, fontSize: 12 },
}));
