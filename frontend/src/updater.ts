import { requireOptionalNativeModule } from "expo-modules-core";
import { Alert, Platform } from "react-native";

// Automatische updates: controleert de nieuwste release op GitHub en installeert na bevestiging.
const UPDATE_URL = "https://github.com/SuriRent/App/releases/download/live/kiosk-update.json";
const CHECK_INTERVAL_MS = 60 * 60 * 1000;

type UpdaterNative = { versionCode(): number; install(url: string): void };
const native = Platform.OS === "android" ? requireOptionalNativeModule<UpdaterNative>("AppUpdater") : null;

let asking = false;

async function check() {
  if (!native || asking) return;
  try {
    const res = await fetch(UPDATE_URL, { cache: "no-store" });
    if (!res.ok) return;
    const info = (await res.json()) as { versionCode: number; versionName?: string; apk: string };
    if (!(info.versionCode > native.versionCode()) || !info.apk) return;
    asking = true;
    Alert.alert(
      "Update beschikbaar",
      `Versie ${info.versionName ?? info.versionCode} is beschikbaar. Nu bijwerken?`,
      [
        { text: "Later", style: "cancel", onPress: () => (asking = false) },
        {
          text: "Bijwerken",
          onPress: () => {
            asking = false;
            native.install(info.apk);
          },
        },
      ],
      { cancelable: true, onDismiss: () => (asking = false) },
    );
  } catch {
    // Geen internet of nog geen release: volgende keer opnieuw.
  }
}

export function startUpdateChecks(): () => void {
  if (!native) return () => {};
  const first = setTimeout(check, 15000);
  const timer = setInterval(check, CHECK_INTERVAL_MS);
  return () => {
    clearTimeout(first);
    clearInterval(timer);
  };
}
