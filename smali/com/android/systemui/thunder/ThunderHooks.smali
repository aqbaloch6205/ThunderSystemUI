# classes.dex

.class public final Lcom/android/systemui/thunder/ThunderHooks;
.super Ljava/lang/Object;
.source "ThunderHooks.java"


# static fields
.field private static sBridge:Ljava/util/function/Function;

.field private static sTried:Z


# direct methods
.method public static battery(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
    .registers 10

    :try_start_0
    invoke-static {}, Landroid/app/ActivityThread;->currentApplication()Landroid/app/Application;

    move-result-object v0

    if-eqz v0, :cond_25

    invoke-static {v0}, Lcom/android/systemui/thunder/ThunderHooks;->ensure(Landroid/content/Context;)V

    sget-object v1, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;

    if-eqz v1, :cond_25

    const/4 v2, 0x5

    new-array v2, v2, [Ljava/lang/Object;

    const/4 v3, 0x0

    aput-object p0, v2, v3

    const/4 v3, 0x1

    aput-object v0, v2, v3

    const/4 v3, 0x2

    aput-object p1, v2, v3

    const/4 v3, 0x3

    aput-object p2, v2, v3

    const/4 v3, 0x4

    aput-object p3, v2, v3

    invoke-interface {v1, v2}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0
    :try_end_23
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_23} :catch_24

    return-object v0

    :catch_24
    move-exception v0

    :cond_25
    const/4 v0, 0x0

    return-object v0
.end method

.method public static batteryIcon(Landroid/view/View;)V
    .registers 5

    :try_start_0
    invoke-virtual {p0}, Landroid/view/View;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lcom/android/systemui/thunder/ThunderHooks;->ensure(Landroid/content/Context;)V

    sget-object v0, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;

    if-eqz v0, :cond_19

    const/4 v1, 0x2

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string v3, "battery"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    aput-object p0, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;
    :try_end_19
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_19} :catch_1a

    :cond_19
    return-void

    :catch_1a
    move-exception v0

    return-void
.end method

.method private static ensure(Landroid/content/Context;)V
    .registers 6

    sget-boolean v0, Lcom/android/systemui/thunder/ThunderHooks;->sTried:Z

    if-eqz v0, :cond_5

    return-void

    :cond_5
    const/4 v0, 0x1

    sput-boolean v0, Lcom/android/systemui/thunder/ThunderHooks;->sTried:Z

    :try_start_8
    const-string v0, "com.thunder.systemui"

    const/4 v1, 0x3

    invoke-virtual {p0, v0, v1}, Landroid/content/Context;->createPackageContext(Ljava/lang/String;I)Landroid/content/Context;

    move-result-object v0

    invoke-virtual {v0}, Landroid/content/Context;->getClassLoader()Ljava/lang/ClassLoader;

    move-result-object v0

    const-string v1, "com.thunder.systemui.hook.SysUiBridge"

    invoke-virtual {v0, v1}, Ljava/lang/ClassLoader;->loadClass(Ljava/lang/String;)Ljava/lang/Class;

    move-result-object v0

    invoke-virtual {v0}, Ljava/lang/Class;->newInstance()Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Ljava/util/function/Function;

    const/4 v1, 0x3

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string v3, "init"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    aput-object p0, v1, v2

    const/4 v2, 0x2

    sget-object v3, Lcom/android/systemui/statusbar/connectivity/ThemeIconController;->refreshCallbacks:Ljava/util/concurrent/CopyOnWriteArrayList;

    aput-object v3, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;

    sput-object v0, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;
    :try_end_34
    .catch Ljava/lang/Throwable; {:try_start_8 .. :try_end_34} :catch_35

    return-void

    :catch_35
    move-exception v0

    return-void
.end method

.method public static signalIcon(IILandroid/content/Context;)Landroid/graphics/drawable/Drawable;
    .registers 8

    :try_start_0
    invoke-static {p2}, Lcom/android/systemui/thunder/ThunderHooks;->ensure(Landroid/content/Context;)V

    sget-object v0, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;

    if-eqz v0, :cond_2d

    const/4 v1, 0x4

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string/jumbo v3, "signal"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    invoke-static {p0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v3

    aput-object v3, v1, v2

    const/4 v2, 0x2

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v3

    aput-object v3, v1, v2

    const/4 v2, 0x3

    aput-object p2, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    instance-of v1, v0, Landroid/graphics/drawable/Drawable;

    if-eqz v1, :cond_2d

    check-cast v0, Landroid/graphics/drawable/Drawable;

    return-object v0
    :try_end_2c
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_2c} :catch_2c

    :catch_2c
    move-exception v0

    :cond_2d
    invoke-static {p0, p1, p2}, Lcom/android/systemui/statusbar/connectivity/ThemeIconController;->getThemedSignalIcon(IILandroid/content/Context;)Landroid/graphics/drawable/Drawable;

    move-result-object v0

    return-object v0
.end method

.method public static stackedIcon(Landroid/view/View;)V
    .registers 5

    :try_start_0
    invoke-virtual {p0}, Landroid/view/View;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lcom/android/systemui/thunder/ThunderHooks;->ensure(Landroid/content/Context;)V

    sget-object v0, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;

    if-eqz v0, :cond_1a

    const/4 v1, 0x2

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string/jumbo v3, "stacked"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    aput-object p0, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;
    :try_end_1a
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_1a} :catch_1b

    :cond_1a
    return-void

    :catch_1b
    move-exception v0

    return-void
.end method

.method public static window(Ljava/lang/Object;Landroid/content/Context;)V
    .registers 6

    :try_start_w
    invoke-static {p1}, Lcom/android/systemui/thunder/ThunderHooks;->ensure(Landroid/content/Context;)V

    sget-object v0, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;

    if-eqz v0, :cond_w

    const/4 v1, 0x2

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string/jumbo v3, "win"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    aput-object p0, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;
    :try_end_w
    .catch Ljava/lang/Throwable; {:try_start_w .. :try_end_w} :catch_w

    :cond_w
    return-void

    :catch_w
    move-exception v0

    return-void
.end method

.method public static barHeight(Landroid/content/Context;I)I
    .registers 6

    :try_start_0
    invoke-static {p0}, Lcom/android/systemui/thunder/ThunderHooks;->ensure(Landroid/content/Context;)V

    sget-object v0, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;

    if-eqz v0, :cond_bh

    const/4 v1, 0x3

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string/jumbo v3, "barh"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    aput-object p0, v1, v2

    const/4 v2, 0x2

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v3

    aput-object v3, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Ljava/lang/Integer;

    invoke-virtual {v0}, Ljava/lang/Integer;->intValue()I

    move-result p1
    :try_end_0
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_0} :catch_bh

    :cond_bh
    return p1

    :catch_bh
    move-exception v0

    return p1
.end method

.method public static statusBar(Landroid/view/View;)V
    .registers 5

    :try_start_0
    invoke-virtual {p0}, Landroid/view/View;->getContext()Landroid/content/Context;

    move-result-object v0

    invoke-static {v0}, Lcom/android/systemui/thunder/ThunderHooks;->ensure(Landroid/content/Context;)V

    sget-object v0, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;

    if-eqz v0, :cond_bar

    const/4 v1, 0x2

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string/jumbo v3, "bar"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    aput-object p0, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;
    :try_end_bar
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_bar} :catch_bar

    :cond_bar
    return-void

    :catch_bar
    move-exception v0

    return-void
.end method

.method public static wifiIcon(ILandroid/content/Context;)Landroid/graphics/drawable/Drawable;
    .registers 7

    :try_start_0
    invoke-static {p1}, Lcom/android/systemui/thunder/ThunderHooks;->ensure(Landroid/content/Context;)V

    sget-object v0, Lcom/android/systemui/thunder/ThunderHooks;->sBridge:Ljava/util/function/Function;

    if-eqz v0, :cond_26

    const/4 v1, 0x3

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string/jumbo v3, "wifi"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    invoke-static {p0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v3

    aput-object v3, v1, v2

    const/4 v2, 0x2

    aput-object p1, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    instance-of v1, v0, Landroid/graphics/drawable/Drawable;

    if-eqz v1, :cond_26

    check-cast v0, Landroid/graphics/drawable/Drawable;

    return-object v0
    :try_end_25
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_25} :catch_25

    :catch_25
    move-exception v0

    :cond_26
    invoke-static {p0, p1}, Lcom/android/systemui/statusbar/connectivity/ThemeIconController;->getThemedWifiIcon(ILandroid/content/Context;)Landroid/graphics/drawable/Drawable;

    move-result-object v0

    return-object v0
.end method
