# BallisticSight

Offline Map & Digital Inclinometer Trajectory App for Android.

## Features
- **Offline Map & Target Pinning:** Built with MapLibre Native Android (supports local `.mbtiles` or offline map styles, plus tap-to-pin target selection).
- **Offline SRTM Terrain Elevation:** Reads local `.hgt` elevation tiles with bilinear interpolation to compute target elevation delta ($\Delta h$).
- **Aerodynamic Drag Ballistics Solver:** 4th-Order Runge-Kutta (RK4) projectile simulation with quadratic air drag and bisection root-finding for both high-arc and low-arc trajectories.
- **Sensor Fusion Sighting HUD:** Real-time pitch (elevation), roll (cant), and tilt-compensated azimuth readout using Android `TYPE_ROTATION_VECTOR` and magnetometer health monitoring, with Tare/Zero calibration and visual/haptic lock indicators.

## Download the app
Download the latest APK here:
https://github.com/Ogabamz/ballistic-sight/releases/latest/download/BallisticSight.apk

Each push to `main` builds a new APK and puts it behind the same link.

## How to use
1. **Weapon:** add your weapon one time (name, launch speed, round weight, round width). Choose it from the list.
2. **Target:** tap the target on the map (street or satellite view; offline map if present).
3. **Aim:** move the phone until the screen says **ON TARGET**.

The lights at the top show GPS, compass and height data. Tap a light to see how to fix it.

## Offline Data Setup on Device
Place optional offline assets into the app's external files directory (`/sdcard/Android/data/com.ballisticsight/files/`):
- `srtm/` — NASA SRTM `.hgt` elevation tiles (e.g., `N09E007.hgt`).
- `maps/offline.mbtiles` — Local vector/raster MBTiles package (falls back to an offline grid/graticule canvas if no MBTiles file is present).
