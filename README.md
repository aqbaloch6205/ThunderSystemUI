# ThunderQsPlugin

Compose QS panel + notifications as a SystemUI plugin APK (`com.thunder.qs`). Loaded at run time by `PluginHost`
in ThunderGlassEngine (framework.jar). This repo has no engine code: `engine-api` holds compile-time stubs of the engine
classes it calls (GlassEngine, ViewGlass, KyantThumb, PanelPlugin, PanelHost). Keep them equal to the engine's signatures.

- Look: **frost** (blur + saturation 1.5, `Modifier.frost`) for tiles, buttons, sliders card, notifications.
  **Glass** (`Modifier.glass`, refraction/rim) only on the media card, plus the lens thumbs of `GlassSlider` / `GlassSwitch`.
  Panel backdrop blur = window blur (compositor), no capture.
- Build: Actions -> "Build QS plugin apk" -> `ThunderQs.apk`.
- Install, on/off key and the SystemUI smali hooks: `HOOKS_QS_PLUGIN.md`.
- Status: written without an Android SDK, not compiled yet.
