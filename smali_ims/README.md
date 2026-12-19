# IMS icon patch (v65)

Two files, drop them into the SystemUI smali (same folders, the one that holds `classes2.dex` content):

1. `com/android/systemui/thunder/ThunderIms.smali` (NEW). Self contained, ThunderHooks.smali is NOT touched. It loads
   `com.thunder.systemui.hook.SysUiBridge` from the Thunder SystemUI app (createPackageContext, like ThunderHooks) and calls
   op `"ims", icon, imageView`. Any error is swallowed: the ROM icon stays.
2. `com/android/systemui/statusbar/pipeline/ims/ui/binder/ImsStatusBarIconBinder$bind$2$1$1$1.smali` (PATCHED, 1 added line):
   right after `IconViewBinder->bind(icon, imageView)` it calls `ThunderIms->after(icon, imageView)`.

The ROM keeps choosing the icon (single / SIM 1 / SIM 2 / both = `ImsIconSet`), the app only redraws it:
VoLTE `0x7f0807fb..fe`, VoNR `0x7f0807ff..802`, Wi-Fi calling `0x7f080803..806` (single, sim1, dual, sim2 order in the set;
the table is in `ImsArt.classify`). If your ROM build has other ids, only that table changes.

Key `thunder_sb_ims_style`: 0 Stock (default, ROM vector), 1 VoLTE, 2 HD, 3 4K.
