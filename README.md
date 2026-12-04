# BallisticSight

Offline Map & Digital Inclinometer Trajectory App for Android.

## Features
- **Offline Map & Target Pinning:** Built with MapLibre Native Android (supports local `.mbtiles` or offline map styles, plus tap-to-pin target selection).
- **Offline SRTM Terrain Elevation:** Reads local `.hgt` elevation tiles with bilinear interpolation to compute target elevation delta ($\Delta h$).
- **Aerodynamic Drag Ballistics Solver:** 4th-Order Runge-Kutta (RK4) projectile simulation with quadratic air drag and bisection root-finding for both high-arc and low-arc trajectories.
- **Sensor Fusion Sighting HUD:** Real-time pitch (elevation), roll (cant), and tilt-compensated azimuth readout using Android `TYPE_ROTATION_VECTOR` and magnetometer health monitoring, with Tare/Zero calibration and visual/haptic lock indicators.

## Building & Installing via GitHub Actions (Zero Local Setup)
1. Push this repository to `https://github.com/Ogabamz/ballistic-sight.git` (`main` branch).
2. Open the **Actions** tab in your GitHub repository.
3. Select the latest **Build Android APK** workflow run and download the **`BallisticSight-debug-apk`** artifact.
4. Transfer `app-debug.apk` to your Android phone and install it.

## Offline Data Setup on Device
Place optional offline assets into the app's external files directory (`/sdcard/Android/data/com.ballisticsight/files/`):
- `srtm/` — NASA SRTM `.hgt` elevation tiles (e.g., `N09E007.hgt`).
- `maps/offline.mbtiles` — Local vector/raster MBTiles package (falls back to an offline grid/graticule canvas if no MBTiles file is present).
