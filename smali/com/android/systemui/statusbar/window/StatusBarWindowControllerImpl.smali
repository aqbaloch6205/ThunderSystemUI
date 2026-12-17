# classes2.dex

.class public final Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;
.super Ljava/lang/Object;
.source "go/retraceme 09d9270287502242d33a43955a322e6b5a29e7c2fc3250ba70552b9861814b38"

# interfaces
.implements Lcom/android/systemui/statusbar/window/StatusBarWindowController;


# instance fields
.field public mBarHeight:I

.field public mConfigurationListener:Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$1;

.field public mContentInsetsProvider:Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProvider;

.field public mContext:Landroid/content/Context;

.field public mCurrentState:Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;

.field public mDisplayId:I

.field public mIWindowManager:Landroid/view/IWindowManager;

.field public mInsetsSourceOwner:Landroid/os/Binder;

.field public mIsAttached:Z

.field public mLaunchAnimationContainer:Landroid/view/ViewGroup;

.field public mLogBuffer:Lcom/android/systemui/log/LogBuffer;

.field public mLp:Landroid/view/WindowManager$LayoutParams;

.field public mLpChanged:Landroid/view/WindowManager$LayoutParams;

.field public mMultiDisplayLogger:Lcom/android/systemui/log/MultiDisplayStatusBarLogger;

.field public mStatusBarConfigurationController:Lcom/android/systemui/statusbar/data/repository/StatusBarConfigurationController;

.field public mStatusBarWindowView:Lcom/android/systemui/statusbar/window/StatusBarWindowView;

.field public mWindowManager:Landroid/view/WindowManager;


# direct methods
.method public static -$$Nest$msetLaunchAnimationRunning(Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;ZLjava/lang/String;)V
    .registers 8

    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mCurrentState:Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;

    iget-boolean v1, v0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mIsLaunchAnimationRunning:Z

    if-ne p1, v1, :cond_7

    return-void

    :cond_7
    iget-object v1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLogBuffer:Lcom/android/systemui/log/LogBuffer;

    sget-object v2, Lcom/android/systemui/log/core/LogLevel;->DEBUG:Lcom/android/systemui/log/core/LogLevel;

    new-instance v3, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$$ExternalSyntheticLambda0;

    const/4 v4, 0x2

    invoke-direct {v3, v4}, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$$ExternalSyntheticLambda0;-><init>(I)V

    const/4 v4, 0x0

    invoke-virtual {v1, p2, v2, v3, v4}, Lcom/android/systemui/log/LogBuffer;->obtain(Ljava/lang/String;Lcom/android/systemui/log/core/LogLevel;Lkotlin/jvm/functions/Function1;Ljava/lang/Throwable;)Lcom/android/systemui/log/core/LogMessage;

    move-result-object p2

    check-cast p2, Lcom/android/systemui/log/LogMessageImpl;

    iput-boolean p1, p2, Lcom/android/systemui/log/LogMessageImpl;->bool1:Z

    invoke-virtual {v1, p2}, Lcom/android/systemui/log/LogBuffer;->commit(Lcom/android/systemui/log/core/LogMessage;)V

    iput-boolean p1, v0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mIsLaunchAnimationRunning:Z

    invoke-virtual {p0, v0}, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->apply(Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;)V

    return-void
.end method


# virtual methods
.method public final apply(Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;)V
    .registers 11

    iget-boolean v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mIsAttached:Z

    if-nez v0, :cond_6

    goto/16 :goto_a6

    :cond_6
    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLogBuffer:Lcom/android/systemui/log/LogBuffer;

    sget-object v1, Lcom/android/systemui/log/core/LogLevel;->DEBUG:Lcom/android/systemui/log/core/LogLevel;

    new-instance v2, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$$ExternalSyntheticLambda0;

    const/4 v3, 0x1

    invoke-direct {v2, v3}, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$$ExternalSyntheticLambda0;-><init>(I)V

    const-string v3, "StatusBarWindowController"

    const/4 v4, 0x0

    invoke-virtual {v0, v3, v1, v2, v4}, Lcom/android/systemui/log/LogBuffer;->obtain(Ljava/lang/String;Lcom/android/systemui/log/core/LogLevel;Lkotlin/jvm/functions/Function1;Ljava/lang/Throwable;)Lcom/android/systemui/log/core/LogMessage;

    move-result-object v1

    iget v2, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mDisplayId:I

    invoke-interface {v1, v2}, Lcom/android/systemui/log/core/LogMessage;->setInt1(I)V

    iget-boolean v2, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mForceStatusBarVisible:Z

    invoke-interface {v1, v2}, Lcom/android/systemui/log/core/LogMessage;->setBool1(Z)V

    iget-boolean v2, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mIsLaunchAnimationRunning:Z

    invoke-interface {v1, v2}, Lcom/android/systemui/log/core/LogMessage;->setBool2(Z)V

    iget-boolean v2, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mOngoingProcessRequiresStatusBarVisible:Z

    invoke-interface {v1, v2}, Lcom/android/systemui/log/core/LogMessage;->setBool3(Z)V

    invoke-virtual {v0, v1}, Lcom/android/systemui/log/LogBuffer;->commit(Lcom/android/systemui/log/core/LogMessage;)V

    iget-boolean v0, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mForceStatusBarVisible:Z

    if-nez v0, :cond_48

    iget-boolean v0, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mIsLaunchAnimationRunning:Z

    if-nez v0, :cond_48

    iget-boolean v0, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mOngoingProcessRequiresStatusBarVisible:Z

    if-eqz v0, :cond_3b

    goto :goto_48

    :cond_3b
    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLpChanged:Landroid/view/WindowManager$LayoutParams;

    iget v1, v0, Landroid/view/WindowManager$LayoutParams;->forciblyShownTypes:I

    invoke-static {}, Landroid/view/WindowInsets$Type;->statusBars()I

    move-result v2

    not-int v2, v2

    and-int/2addr v1, v2

    iput v1, v0, Landroid/view/WindowManager$LayoutParams;->forciblyShownTypes:I

    goto :goto_53

    :cond_48
    :goto_48
    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLpChanged:Landroid/view/WindowManager$LayoutParams;

    iget v1, v0, Landroid/view/WindowManager$LayoutParams;->forciblyShownTypes:I

    invoke-static {}, Landroid/view/WindowInsets$Type;->statusBars()I

    move-result v2

    or-int/2addr v1, v2

    iput v1, v0, Landroid/view/WindowManager$LayoutParams;->forciblyShownTypes:I

    :goto_53
    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLpChanged:Landroid/view/WindowManager$LayoutParams;

    iget-boolean v1, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mIsLaunchAnimationRunning:Z

    const/4 v2, -0x1

    if-eqz v1, :cond_5c

    move v1, v2

    goto :goto_5e

    :cond_5c
    iget v1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mBarHeight:I

    iget-object v3, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-static {p0, v3}, Lcom/android/systemui/thunder/ThunderHooks;->window(Ljava/lang/Object;Landroid/content/Context;)V

    invoke-static {v3, v1}, Lcom/android/systemui/thunder/ThunderHooks;->barHeight(Landroid/content/Context;I)I

    move-result v1

    :goto_5e
    iput v1, v0, Landroid/view/WindowManager$LayoutParams;->height:I

    const/4 v0, 0x0

    move v1, v0

    :goto_62
    const/4 v3, 0x3

    if-gt v1, v3, :cond_91

    iget-object v3, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-static {v3, v1}, Lcom/android/internal/policy/SystemBarUtils;->getStatusBarHeightForRotation(Landroid/content/Context;I)I

    move-result v3

    iget-object v4, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-static {v4, v3}, Lcom/android/systemui/thunder/ThunderHooks;->barHeight(Landroid/content/Context;I)I

    move-result v3

    iget-object v4, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLpChanged:Landroid/view/WindowManager$LayoutParams;

    iget-object v4, v4, Landroid/view/WindowManager$LayoutParams;->paramsForRotation:[Landroid/view/WindowManager$LayoutParams;

    aget-object v4, v4, v1

    iget-boolean v5, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mIsLaunchAnimationRunning:Z

    if-eqz v5, :cond_77

    move v5, v2

    goto :goto_78

    :cond_77
    move v5, v3

    :goto_78
    iput v5, v4, Landroid/view/WindowManager$LayoutParams;->height:I

    iget-object v4, v4, Landroid/view/WindowManager$LayoutParams;->providedInsets:[Landroid/view/InsetsFrameProvider;

    if-eqz v4, :cond_8e

    array-length v5, v4

    move v6, v0

    :goto_80
    if-ge v6, v5, :cond_8e

    aget-object v7, v4, v6

    invoke-static {v0, v3, v0, v0}, Landroid/graphics/Insets;->of(IIII)Landroid/graphics/Insets;

    move-result-object v8

    invoke-virtual {v7, v8}, Landroid/view/InsetsFrameProvider;->setInsetsSize(Landroid/graphics/Insets;)Landroid/view/InsetsFrameProvider;

    add-int/lit8 v6, v6, 0x1

    goto :goto_80

    :cond_8e
    add-int/lit8 v1, v1, 0x1

    goto :goto_62

    :cond_91
    iget-object p1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLp:Landroid/view/WindowManager$LayoutParams;

    if-eqz p1, :cond_a6

    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLpChanged:Landroid/view/WindowManager$LayoutParams;

    invoke-virtual {p1, v0}, Landroid/view/WindowManager$LayoutParams;->copyFrom(Landroid/view/WindowManager$LayoutParams;)I

    move-result p1

    if-eqz p1, :cond_a6

    iget-object p1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mWindowManager:Landroid/view/WindowManager;

    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mStatusBarWindowView:Lcom/android/systemui/statusbar/window/StatusBarWindowView;

    iget-object p0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLp:Landroid/view/WindowManager$LayoutParams;

    invoke-interface {p1, v0, p0}, Landroid/view/WindowManager;->updateViewLayout(Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V

    :cond_a6
    :goto_a6
    return-void
.end method

.method public final calculateStatusBarLocationsForAllRotations()V
    .registers 6

    const/4 v0, 0x4

    new-array v0, v0, [Landroid/graphics/Rect;

    iget-object v1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-virtual {v1}, Landroid/content/Context;->getDisplay()Landroid/view/Display;

    move-result-object v1

    invoke-virtual {v1}, Landroid/view/Display;->getCutout()Landroid/view/DisplayCutout;

    move-result-object v1

    iget-object v2, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContentInsetsProvider:Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProvider;

    move-object v3, v2

    check-cast v3, Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProviderImpl;

    const/4 v4, 0x0

    invoke-virtual {v3, v4, v1}, Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProviderImpl;->getBoundingRectForPrivacyChipForRotation(ILandroid/view/DisplayCutout;)Landroid/graphics/Rect;

    move-result-object v3

    aput-object v3, v0, v4

    move-object v3, v2

    check-cast v3, Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProviderImpl;

    const/4 v4, 0x1

    invoke-virtual {v3, v4, v1}, Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProviderImpl;->getBoundingRectForPrivacyChipForRotation(ILandroid/view/DisplayCutout;)Landroid/graphics/Rect;

    move-result-object v3

    aput-object v3, v0, v4

    move-object v3, v2

    check-cast v3, Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProviderImpl;

    const/4 v4, 0x2

    invoke-virtual {v3, v4, v1}, Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProviderImpl;->getBoundingRectForPrivacyChipForRotation(ILandroid/view/DisplayCutout;)Landroid/graphics/Rect;

    move-result-object v3

    aput-object v3, v0, v4

    check-cast v2, Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProviderImpl;

    const/4 v3, 0x3

    invoke-virtual {v2, v3, v1}, Lcom/android/systemui/statusbar/layout/StatusBarContentInsetsProviderImpl;->getBoundingRectForPrivacyChipForRotation(ILandroid/view/DisplayCutout;)Landroid/graphics/Rect;

    move-result-object v1

    aput-object v1, v0, v3

    :try_start_36
    iget-object v1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mIWindowManager:Landroid/view/IWindowManager;

    iget-object p0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-virtual {p0}, Landroid/content/Context;->getDisplayId()I

    move-result p0

    invoke-interface {v1, p0, v0}, Landroid/view/IWindowManager;->updateStaticPrivacyIndicatorBounds(I[Landroid/graphics/Rect;)V
    :try_end_41
    .catch Landroid/os/RemoteException; {:try_start_36 .. :try_end_41} :catch_41

    :catch_41
    return-void
.end method

.method public final getBarLayoutParamsForRotation(I)Landroid/view/WindowManager$LayoutParams;
    .registers 9

    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-static {v0, p1}, Lcom/android/internal/policy/SystemBarUtils;->getStatusBarHeightForRotation(Landroid/content/Context;I)I

    move-result v3

    invoke-static {v0, v3}, Lcom/android/systemui/thunder/ThunderHooks;->barHeight(Landroid/content/Context;I)I

    move-result v3

    new-instance v1, Landroid/view/WindowManager$LayoutParams;

    const v5, -0x7ffffff8

    const/4 v6, -0x3

    const/4 v2, -0x1

    const/16 v4, 0x7d0

    invoke-direct/range {v1 .. v6}, Landroid/view/WindowManager$LayoutParams;-><init>(IIIII)V

    iget p1, v1, Landroid/view/WindowManager$LayoutParams;->privateFlags:I

    const/high16 v0, 0x1000000

    or-int/2addr p1, v0

    iput p1, v1, Landroid/view/WindowManager$LayoutParams;->privateFlags:I

    new-instance p1, Landroid/os/Binder;

    invoke-direct {p1}, Landroid/os/Binder;-><init>()V

    iput-object p1, v1, Landroid/view/WindowManager$LayoutParams;->token:Landroid/os/IBinder;

    const/16 p1, 0x30

    iput p1, v1, Landroid/view/WindowManager$LayoutParams;->gravity:I

    const/4 p1, 0x0

    invoke-virtual {v1, p1}, Landroid/view/WindowManager$LayoutParams;->setFitInsetsTypes(I)V

    iget v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mDisplayId:I

    if-nez v0, :cond_2f

    const-string v0, ""

    goto :goto_37

    :cond_2f
    const-string v2, "(displayId="

    const-string v4, ")"

    invoke-static {v0, v2, v4}, Landroidx/compose/runtime/OpaqueKey$$ExternalSyntheticOutline0;->m(ILjava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object v0

    :goto_37
    const-string v2, "StatusBar"

    invoke-virtual {v2, v0}, Ljava/lang/String;->concat(Ljava/lang/String;)Ljava/lang/String;

    move-result-object v0

    invoke-virtual {v1, v0}, Landroid/view/WindowManager$LayoutParams;->setTitle(Ljava/lang/CharSequence;)V

    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-virtual {v0}, Landroid/content/Context;->getPackageName()Ljava/lang/String;

    move-result-object v0

    iput-object v0, v1, Landroid/view/WindowManager$LayoutParams;->packageName:Ljava/lang/String;

    const/4 v0, 0x3

    iput v0, v1, Landroid/view/WindowManager$LayoutParams;->layoutInDisplayCutoutMode:I

    new-instance v2, Landroid/view/InsetsFrameProvider;

    iget-object v4, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mInsetsSourceOwner:Landroid/os/Binder;

    invoke-static {}, Landroid/view/WindowInsets$Type;->mandatorySystemGestures()I

    move-result v5

    invoke-direct {v2, v4, p1, v5}, Landroid/view/InsetsFrameProvider;-><init>(Ljava/lang/Object;II)V

    iget-object v4, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-virtual {v4}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;

    move-result-object v4

    const v5, 0x1050199

    invoke-virtual {v4, v5}, Landroid/content/res/Resources;->getDimensionPixelSize(I)I

    move-result v4

    if-lez v4, :cond_6c

    invoke-static {p1, v4, p1, p1}, Landroid/graphics/Insets;->of(IIII)Landroid/graphics/Insets;

    move-result-object v4

    invoke-virtual {v2, v4}, Landroid/view/InsetsFrameProvider;->setMinimalInsetsSizeInDisplayCutoutSafe(Landroid/graphics/Insets;)Landroid/view/InsetsFrameProvider;

    :cond_6c
    new-array v0, v0, [Landroid/view/InsetsFrameProvider;

    new-instance v4, Landroid/view/InsetsFrameProvider;

    iget-object v5, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mInsetsSourceOwner:Landroid/os/Binder;

    invoke-static {}, Landroid/view/WindowInsets$Type;->statusBars()I

    move-result v6

    invoke-direct {v4, v5, p1, v6}, Landroid/view/InsetsFrameProvider;-><init>(Ljava/lang/Object;II)V

    invoke-static {p1, v3, p1, p1}, Landroid/graphics/Insets;->of(IIII)Landroid/graphics/Insets;

    move-result-object v5

    invoke-virtual {v4, v5}, Landroid/view/InsetsFrameProvider;->setInsetsSize(Landroid/graphics/Insets;)Landroid/view/InsetsFrameProvider;

    move-result-object v4

    aput-object v4, v0, p1

    new-instance v4, Landroid/view/InsetsFrameProvider;

    iget-object p0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mInsetsSourceOwner:Landroid/os/Binder;

    invoke-static {}, Landroid/view/WindowInsets$Type;->tappableElement()I

    move-result v5

    invoke-direct {v4, p0, p1, v5}, Landroid/view/InsetsFrameProvider;-><init>(Ljava/lang/Object;II)V

    invoke-static {p1, v3, p1, p1}, Landroid/graphics/Insets;->of(IIII)Landroid/graphics/Insets;

    move-result-object p0

    invoke-virtual {v4, p0}, Landroid/view/InsetsFrameProvider;->setInsetsSize(Landroid/graphics/Insets;)Landroid/view/InsetsFrameProvider;

    move-result-object p0

    const/4 p1, 0x1

    aput-object p0, v0, p1

    const/4 p0, 0x2

    aput-object v2, v0, p0

    iput-object v0, v1, Landroid/view/WindowManager$LayoutParams;->providedInsets:[Landroid/view/InsetsFrameProvider;

    return-object v1
.end method

.method public final refreshStatusBarHeight()V
    .registers 3

    const-string v0, "StatusBarWindowController#refreshStatusBarHeight"

    invoke-static {v0}, Landroid/os/Trace;->beginSection(Ljava/lang/String;)V

    :try_start_5
    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-static {v0}, Lcom/android/internal/policy/SystemBarUtils;->getStatusBarHeight(Landroid/content/Context;)I

    move-result v0

    iget-object v1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mContext:Landroid/content/Context;

    invoke-static {v1, v0}, Lcom/android/systemui/thunder/ThunderHooks;->barHeight(Landroid/content/Context;I)I

    move-result v0

    iget v1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mBarHeight:I

    if-eq v1, v0, :cond_16

    iput v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mBarHeight:I

    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mCurrentState:Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;

    invoke-virtual {p0, v0}, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->apply(Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;)V
    :try_end_16
    .catchall {:try_start_5 .. :try_end_16} :catchall_1a

    :cond_16
    invoke-static {}, Landroid/os/Trace;->endSection()V

    return-void

    :catchall_1a
    move-exception p0

    invoke-static {}, Landroid/os/Trace;->endSection()V

    throw p0
.end method

.method public final setForceStatusBarVisible(Ljava/lang/String;Z)V
    .registers 7

    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLogBuffer:Lcom/android/systemui/log/LogBuffer;

    sget-object v1, Lcom/android/systemui/log/core/LogLevel;->DEBUG:Lcom/android/systemui/log/core/LogLevel;

    new-instance v2, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$$ExternalSyntheticLambda0;

    const/4 v3, 0x0

    invoke-direct {v2, v3}, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$$ExternalSyntheticLambda0;-><init>(I)V

    const/4 v3, 0x0

    invoke-virtual {v0, p1, v1, v2, v3}, Lcom/android/systemui/log/LogBuffer;->obtain(Ljava/lang/String;Lcom/android/systemui/log/core/LogLevel;Lkotlin/jvm/functions/Function1;Ljava/lang/Throwable;)Lcom/android/systemui/log/core/LogMessage;

    move-result-object p1

    move-object v1, p1

    check-cast v1, Lcom/android/systemui/log/LogMessageImpl;

    iput-boolean p2, v1, Lcom/android/systemui/log/LogMessageImpl;->bool1:Z

    invoke-virtual {v0, p1}, Lcom/android/systemui/log/LogBuffer;->commit(Lcom/android/systemui/log/core/LogMessage;)V

    iget-object p1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mCurrentState:Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;

    iput-boolean p2, p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;->mForceStatusBarVisible:Z

    invoke-virtual {p0, p1}, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->apply(Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$State;)V

    return-void
.end method

.method public final wrapAnimationControllerIfInStatusBar(Landroid/view/View;Lcom/android/systemui/animation/ActivityTransitionAnimator$Controller;)Ljava/util/Optional;
    .registers 4

    iget-object v0, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mStatusBarWindowView:Lcom/android/systemui/statusbar/window/StatusBarWindowView;

    if-eq p1, v0, :cond_9

    invoke-static {}, Ljava/util/Optional;->empty()Ljava/util/Optional;

    move-result-object p0

    return-object p0

    :cond_9
    iget-object p1, p0, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;->mLaunchAnimationContainer:Landroid/view/ViewGroup;

    invoke-interface {p2, p1}, Lcom/android/systemui/animation/TransitionAnimator$Controller;->setTransitionContainer(Landroid/view/ViewGroup;)V

    new-instance p1, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$2;

    invoke-direct {p1, p0, p2, p2}, Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl$2;-><init>(Lcom/android/systemui/statusbar/window/StatusBarWindowControllerImpl;Lcom/android/systemui/animation/ActivityTransitionAnimator$Controller;Lcom/android/systemui/animation/ActivityTransitionAnimator$Controller;)V

    invoke-static {p1}, Ljava/util/Optional;->of(Ljava/lang/Object;)Ljava/util/Optional;

    move-result-object p0

    return-object p0
.end method
