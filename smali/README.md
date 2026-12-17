# smali (A17 SystemUI)

Files to copy over the decompiled SystemUI smali (same path under `smali*/`):

- `com/android/systemui/thunder/ThunderHooks.smali`: the entry points into this app (battery, signal, wifi, stacked, and `statusBar(View)` for the bar size / position).
- `com/android/systemui/thunder/ThunderRenderer.smali`: unchanged.
- `com/android/systemui/statusbar/phone/PhoneStatusBarView.smali`: `onFinishInflate` ends with `ThunderHooks.statusBar(this)`.
- `com/android/systemui/statusbar/phone/KeyguardStatusBarView.smali`: same, for the lock screen bar.

The only change in the two views is one line before `return-void` of `onFinishInflate`:

    invoke-static {p0}, Lcom/android/systemui/thunder/ThunderHooks;->statusBar(Landroid/view/View;)V

Everything else (what moves, by how much) is Kotlin in this app: `hook/BarTuner.kt`, setting `thunder_sb_bar_layout`
(12 numbers: home start, home end, lock start, lock end; each size %, x dp, y dp). A half that is left at 100 / 0 / 0 is never touched.

## Bar height (v32)

- `com/android/systemui/thunder/ThunderHooks.smali`: new `barHeight(Context, int)I`.
- `com/android/systemui/statusbar/window/StatusBarWindowControllerImpl.smali`: the four places that read the status bar height
  (`apply` twice, `getBarLayoutParamsForRotation`, `refreshStatusBarHeight`) pass it through `ThunderHooks.barHeight`.
  The extra height (setting `thunder_sb_bar_height`, dp) is read when SystemUI starts: press "Restart SystemUI".
