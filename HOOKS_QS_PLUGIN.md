# Thunder QS plugin: install + smali hooks

## Kaise chalta hai
```
SystemUI smali (chhote hooks)  ->  com.thunder.glass.plugin.PluginHost   (engine, framework.jar)
                                        | createPackageContext("com.thunder.qs", INCLUDE_CODE)
                                        v
                               ThunderQs.apk (Compose panel, apni classloader, apna Kotlin/Compose)
                               - panel window (TYPE_NOTIFICATION_SHADE) stock shade ke expansion ko follow karta hai
                               - surfaces: FROST (blur + saturation 1.5, GlassEngine.drawFrost) almost everywhere;
                                 full GLASS (drawRegionAt, Kyant thumbs) sirf media card + slider/switch thumb
                               - poore panel ka backdrop blur = window ka apna compositor blur (capture nahi)
```
- Plugin apni classloader mein hai (parent = boot only): Compose + Kotlin framework.jar mein nahi aate.
- Plugin SystemUI ke process/uid mein chalta hai, isliye saari system services `host.context` (SystemUI ka context) se li hain.
- Standard AOSP PluginManager use nahi kiya: wo non-debug build par allow-list maangta hai, interface SystemUI ke andar chahiye, aur A16+ mein QS plugin fragment scene-container ke saath nahi chalta.

## Install / on-off
```
adb install -r ThunderQs.apk            # ya ROM mein /system_ext/app/ThunderQs/ThunderQs.apk (priv-app zaroori nahi)
adb shell killall com.android.systemui   # APK update ke baad (purani classes SystemUI mein loaded rehti hain)
adb shell settings put system thunder_glass_qs_plugin 1   # 1 = plugin panel, 0 = stock
adb logcat -s ThunderGlass ThunderQs
```
Log mein `qs plugin loaded from com.thunder.qs` aana chahiye. Key flip karne se live load/unload hota hai.
Apni purani com.thunder.qcloud wali key ko isi se jodna ho to `PluginHost.isActive()` ko wahan se call karo (key ON = stock quiet).

## Smali hooks: zaroori (panel + notifications)

Sab `invoke-static` hain, class `Lcom/thunder/glass/plugin/PluginHost;`. Har jagah method ki pehli instruction (`.prologue` ke baad) jab tak alag na likha ho.

| # | Smali file (SystemUI) | Method | Hook |
|---|---|---|---|
| 1 | `com/android/systemui/statusbar/NotificationListener.smali` | `onListenerConnected()V` (return-void se pehle) | `invoke-static {p0}, ...->onNotifConnected(Landroid/service/notification/NotificationListenerService;)V` |
| 2 | same | `onNotificationPosted(Landroid/service/notification/StatusBarNotification;Landroid/service/notification/NotificationListenerService$RankingMap;)V` | `invoke-static {p1, p2}, ...->onNotifPosted(Landroid/service/notification/StatusBarNotification;Landroid/service/notification/NotificationListenerService$RankingMap;)V` |
| 3 | same | `onNotificationRemoved(Landroid/service/notification/StatusBarNotification;Landroid/service/notification/NotificationListenerService$RankingMap;I)V` | `invoke-static {p1, p2, p3}, ...->onNotifRemoved(Landroid/service/notification/StatusBarNotification;Landroid/service/notification/NotificationListenerService$RankingMap;I)V` |
| 4 | same | `onNotificationRankingUpdate(Landroid/service/notification/NotificationListenerService$RankingMap;)V` | `invoke-static {p1}, ...->onNotifRanking(Landroid/service/notification/NotificationListenerService$RankingMap;)V` |
| 5 | `com/android/systemui/shade/ShadeExpansionStateManager.smali` | `onPanelExpansionChanged(Lcom/android/systemui/shade/ShadeExpansionChangeEvent;)V` | `invoke-static {p1}, ...->onShadeExpansionEvent(Ljava/lang/Object;)V` |
| 6 | `com/android/systemui/shade/NotificationShadeWindowView.smali` | `dispatchDraw(Landroid/graphics/Canvas;)V` | (neeche) stock shade ko plugin dikhte waqt chhupao |
| 7 | engine ka purana hook | `ViewRootImpl.setView` -> `GlassEngine.onWindowAdded` | pehle se hai; plugin window ka glass isi se track hota hai |

Hook 6 (`.locals` kam se kam 1):
```smali
invoke-static {}, Lcom/thunder/glass/plugin/PluginHost;->hidesStockShade()Z
move-result v0
if-eqz v0, :thunder_stock_draw
return-void
:thunder_stock_draw
```
Note: ye lockscreen ka content bhi tab nahi banata jab plugin panel khula ho (hidesStockShade sirf panel khule hone par true hai).

## Optional
| Smali | Method | Hook |
|---|---|---|
| `com/android/systemui/statusbar/policy/KeyguardStateControllerImpl.smali` | `notifyKeyguardState(ZZ)V` | `invoke-static {p1, p2}, ...->onKeyguard(ZZ)V` (locked par notification text "Content hidden") |
| `com/android/systemui/qs/QSImpl.smali` (ya jo A17 mein QS expansion deta hai) | `setQsExpansion(FFFF)V` | `invoke-static {p1}, ...->onQsExpansion(F)V` |

## Abhi nahi hai (phase 2, iske liye mujhe aapki smali chahiye)
1. **Stock tiles bridge**: abhi plugin ke 10 tiles platform APIs se bane hain (Wi-Fi, BT, data, airplane, torch, rotate, DND, saver, location, dark). Stock tile list/state/click ke liye `QSTileHost` / `CurrentTilesInteractorImpl` / `TileSpec` ki smali.
2. **Locked par notification tap**: `ActivityStarter.dismissKeyguardThenExecute` (abhi locked par tap kuch nahi karta).
3. **Heads-up + lockscreen notifications** abhi stock hi hain.
4. **A17 scene container**: agar `ShadeExpansionStateManager` call hi nahi hota (flexiglass on), expansion `ShadeInteractor`/`SceneInteractor` se lena hoga. Check: `grep -rl "SceneContainerFlag" smali*/ | head` ya `Flags` mein `scene_container` ki default value.
5. Plugin se status-bar pull gesture ko pura replace karna (abhi stock gesture chalta hai, plugin sirf follow karta hai).

## Mujhe bhejne wali smali files
`NotificationListener.smali`, `ShadeExpansionStateManager.smali`, `ShadeExpansionChangeEvent.smali`, `NotificationShadeWindowView.smali`, `KeyguardStateControllerImpl.smali`, `QSImpl.smali` (ya A17 ka QS expansion wala class), aur upar wale `grep` ka output. Phir exact patch bana dunga (registers/.locals dekh ke).
