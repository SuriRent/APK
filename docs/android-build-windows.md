# Android APK bouwen op Windows

1. `cd frontend; npm install --ignore-scripts; npx expo prebuild --platform android --no-install`
2. Bouw in een kort pad (bijv. `C:\b\f`), anders breken CMake/ninja op de 260-tekens-limiet.
   Zet in `android\app\build.gradle` binnen `android { }`:
   `externalNativeBuild { cmake { buildStagingDirectory = file('C:/c') } }`
3. Linker-fout `undefined symbol: operator new` (NDK 27 + CMake 3.22): voeg `-lc++_shared` toe aan de
   shared linker-opties van de CMake-targets (expo-modules-core, react-native-screens, worklets,
   gesture-handler en `react-native/ReactAndroid/cmake-utils/default-app-setup/CMakeLists.txt`).
4. `cd android; gradlew assembleRelease -x lint` (JDK 17, Android SDK 35/36, NDK 27, CMake 3.22.1).
