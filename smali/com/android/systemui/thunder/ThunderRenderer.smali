# classes.dex

.class public Lcom/android/systemui/thunder/ThunderRenderer;
.super Ljava/lang/Object;


# static fields
.field public static raw:I

.field private static sField:Ljava/lang/reflect/Field;

.field private static sN:I

.field private static sTick:Landroidx/compose/runtime/MutableState;

.field private static sView:Lcom/android/systemui/thunder/BatteryIconView;


# direct methods
.method static constructor <clinit>()V
    .registers 2

    const/4 v0, 0x0

    invoke-static {v0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v0

    invoke-static {v0}, Landroidx/compose/runtime/SnapshotStateKt;->mutableStateOf$default(Ljava/lang/Object;)Landroidx/compose/runtime/ParcelableSnapshotMutableState;

    move-result-object v0

    sput-object v0, Lcom/android/systemui/thunder/ThunderRenderer;->sTick:Landroidx/compose/runtime/MutableState;

    return-void
.end method

.method public static bump()V
    .registers 3

    sget v0, Lcom/android/systemui/thunder/ThunderRenderer;->sN:I

    add-int/lit8 v0, v0, 0x1

    sput v0, Lcom/android/systemui/thunder/ThunderRenderer;->sN:I

    invoke-static {v0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v0

    sget-object v1, Lcom/android/systemui/thunder/ThunderRenderer;->sTick:Landroidx/compose/runtime/MutableState;

    invoke-interface {v1, v0}, Landroidx/compose/runtime/MutableState;->setValue(Ljava/lang/Object;)V

    return-void
.end method

.method public static draw(Landroidx/compose/ui/graphics/drawscope/DrawScope;)V
    .registers 10

    :try_start_0
    sget-object v0, Lcom/android/systemui/thunder/ThunderRenderer;->sTick:Landroidx/compose/runtime/MutableState;

    invoke-interface {v0}, Landroidx/compose/runtime/State;->getValue()Ljava/lang/Object;

    invoke-interface {p0}, Landroidx/compose/ui/graphics/drawscope/DrawScope;->getSize-NH-jbRc()J

    move-result-wide v2

    const-wide v4, 0xffffffffL

    and-long/2addr v4, v2

    long-to-int v4, v4

    invoke-static {v4}, Ljava/lang/Float;->intBitsToFloat(I)F

    move-result v4

    float-to-int v4, v4

    const/16 v5, 0x20

    shr-long/2addr v2, v5

    long-to-int v2, v2

    invoke-static {v2}, Ljava/lang/Float;->intBitsToFloat(I)F

    move-result v2

    float-to-int v2, v2

    invoke-interface {p0}, Landroidx/compose/ui/graphics/drawscope/DrawScope;->getDrawContext()Landroidx/compose/ui/graphics/drawscope/CanvasDrawScope$drawContext$1;

    move-result-object v3

    invoke-virtual {v3}, Landroidx/compose/ui/graphics/drawscope/CanvasDrawScope$drawContext$1;->getCanvas()Landroidx/compose/ui/graphics/Canvas;

    move-result-object v3

    invoke-static {v3}, Lcom/android/systemui/thunder/ThunderRenderer;->nat(Ljava/lang/Object;)Landroid/graphics/Canvas;

    move-result-object v3

    if-eqz v3, :cond_3d

    invoke-static {v2}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v5

    invoke-static {v4}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v6

    const-string v1, "bdraw"

    invoke-static {v1, v3, v5, v6}, Lcom/android/systemui/thunder/ThunderHooks;->battery(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v1

    if-eqz v1, :cond_3d

    return-void

    :cond_3d
    invoke-static {}, Lcom/android/systemui/thunder/ThunderRenderer;->view()Lcom/android/systemui/thunder/BatteryIconView;

    move-result-object v0

    sget v1, Lcom/android/systemui/thunder/ThunderRenderer;->raw:I

    invoke-virtual {v0, v1}, Lcom/android/systemui/thunder/BatteryIconView;->setStyleRaw(I)V

    invoke-interface {p0}, Landroidx/compose/ui/graphics/drawscope/DrawScope;->getSize-NH-jbRc()J

    move-result-wide v2

    const-wide v4, 0xffffffffL

    and-long/2addr v4, v2

    long-to-int v4, v4

    invoke-static {v4}, Ljava/lang/Float;->intBitsToFloat(I)F

    move-result v4

    float-to-int v4, v4

    const/16 v5, 0x20

    shr-long/2addr v2, v5

    long-to-int v2, v2

    invoke-static {v2}, Ljava/lang/Float;->intBitsToFloat(I)F

    move-result v2

    float-to-int v2, v2

    invoke-virtual {v0}, Landroid/view/View;->getWidth()I

    move-result v3

    if-ne v3, v2, :cond_6b

    invoke-virtual {v0}, Landroid/view/View;->getHeight()I

    move-result v3

    if-eq v3, v4, :cond_6f

    :cond_6b
    const/4 v3, 0x0

    invoke-virtual {v0, v3, v3, v2, v4}, Landroid/view/View;->layout(IIII)V

    :cond_6f
    invoke-interface {p0}, Landroidx/compose/ui/graphics/drawscope/DrawScope;->getDrawContext()Landroidx/compose/ui/graphics/drawscope/CanvasDrawScope$drawContext$1;

    move-result-object v3

    invoke-virtual {v3}, Landroidx/compose/ui/graphics/drawscope/CanvasDrawScope$drawContext$1;->getCanvas()Landroidx/compose/ui/graphics/Canvas;

    move-result-object v3

    invoke-static {v3}, Lcom/android/systemui/thunder/ThunderRenderer;->nat(Ljava/lang/Object;)Landroid/graphics/Canvas;

    move-result-object v3

    if-eqz v3, :cond_80

    invoke-virtual {v0, v3}, Landroid/view/View;->draw(Landroid/graphics/Canvas;)V
    :try_end_80
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_80} :catch_81

    :cond_80
    return-void

    :catch_81
    move-exception v0

    invoke-static {v0}, Landroid/util/Log;->getStackTraceString(Ljava/lang/Throwable;)Ljava/lang/String;

    move-result-object v0

    const-string v1, "ThunderRenderer"

    invoke-static {v1, v0}, Landroid/util/Log;->e(Ljava/lang/String;Ljava/lang/String;)I

    return-void
.end method

.method public static height()F
    .registers 3

    :try_start_0
    sget-object v0, Lcom/android/systemui/thunder/ThunderRenderer;->sTick:Landroidx/compose/runtime/MutableState;

    invoke-interface {v0}, Landroidx/compose/runtime/State;->getValue()Ljava/lang/Object;

    const-string v0, "bh"

    const/4 v1, 0x0

    invoke-static {v0, v1, v1, v1}, Lcom/android/systemui/thunder/ThunderHooks;->battery(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    instance-of v1, v0, Ljava/lang/Float;

    if-eqz v1, :cond_17

    check-cast v0, Ljava/lang/Float;

    invoke-virtual {v0}, Ljava/lang/Float;->floatValue()F

    move-result v0

    return v0

    :cond_17
    invoke-static {}, Lcom/android/systemui/thunder/ThunderRenderer;->view()Lcom/android/systemui/thunder/BatteryIconView;

    move-result-object v0

    sget v1, Lcom/android/systemui/thunder/ThunderRenderer;->raw:I

    invoke-virtual {v0, v1}, Lcom/android/systemui/thunder/BatteryIconView;->setStyleRaw(I)V

    const/4 v1, 0x0

    invoke-virtual {v0, v1, v1}, Landroid/view/View;->measure(II)V

    invoke-virtual {v0}, Landroid/view/View;->getMeasuredHeight()I

    move-result v0

    int-to-float v0, v0
    :try_end_29
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_29} :catch_2a

    return v0

    :catch_2a
    move-exception v0

    invoke-static {v0}, Landroid/util/Log;->getStackTraceString(Ljava/lang/Throwable;)Ljava/lang/String;

    move-result-object v0

    const-string v1, "ThunderRenderer"

    invoke-static {v1, v0}, Landroid/util/Log;->e(Ljava/lang/String;Ljava/lang/String;)I

    const/4 v0, 0x0

    return v0
.end method

.method private static nat(Ljava/lang/Object;)Landroid/graphics/Canvas;
    .registers 9

    sget-object v0, Lcom/android/systemui/thunder/ThunderRenderer;->sField:Ljava/lang/reflect/Field;

    if-nez v0, :cond_2e

    invoke-virtual {p0}, Ljava/lang/Object;->getClass()Ljava/lang/Class;

    move-result-object v1

    :goto_8
    if-eqz v1, :cond_2c

    invoke-virtual {v1}, Ljava/lang/Class;->getDeclaredFields()[Ljava/lang/reflect/Field;

    move-result-object v2

    array-length v3, v2

    const/4 v4, 0x0

    :goto_10
    if-ge v4, v3, :cond_27

    aget-object v5, v2, v4

    invoke-virtual {v5}, Ljava/lang/reflect/Field;->getType()Ljava/lang/Class;

    move-result-object v6

    const-class v7, Landroid/graphics/Canvas;

    if-ne v6, v7, :cond_24

    const/4 v6, 0x1

    invoke-virtual {v5, v6}, Ljava/lang/reflect/Field;->setAccessible(Z)V

    sput-object v5, Lcom/android/systemui/thunder/ThunderRenderer;->sField:Ljava/lang/reflect/Field;

    move-object v0, v5

    goto :goto_2e

    :cond_24
    add-int/lit8 v4, v4, 0x1

    goto :goto_10

    :cond_27
    invoke-virtual {v1}, Ljava/lang/Class;->getSuperclass()Ljava/lang/Class;

    move-result-object v1

    goto :goto_8

    :cond_2c
    const/4 v0, 0x0

    return-object v0

    :cond_2e
    :goto_2e
    invoke-virtual {v0, p0}, Ljava/lang/reflect/Field;->get(Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Landroid/graphics/Canvas;

    return-object v0
.end method

.method public static setRaw(I)V
    .registers 2

    sget v0, Lcom/android/systemui/thunder/ThunderRenderer;->raw:I

    if-eq v0, p0, :cond_9

    sput p0, Lcom/android/systemui/thunder/ThunderRenderer;->raw:I

    invoke-static {}, Lcom/android/systemui/thunder/ThunderRenderer;->bump()V

    :cond_9
    return-void
.end method

.method public static tint(I)V
    .registers 4

    :try_start_0
    invoke-static {p0}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v0

    const-string v1, "btint"

    const/4 v2, 0x0

    invoke-static {v1, v0, v2, v2}, Lcom/android/systemui/thunder/ThunderHooks;->battery(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    invoke-static {}, Lcom/android/systemui/thunder/ThunderRenderer;->view()Lcom/android/systemui/thunder/BatteryIconView;

    move-result-object v0

    invoke-virtual {v0, p0}, Lcom/android/systemui/thunder/BatteryIconView;->stockTint(I)V
    :try_end_11
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_11} :catch_11

    :catch_11
    return-void
.end method

.method private static view()Lcom/android/systemui/thunder/BatteryIconView;
    .registers 3

    sget-object v0, Lcom/android/systemui/thunder/ThunderRenderer;->sView:Lcom/android/systemui/thunder/BatteryIconView;

    if-eqz v0, :cond_5

    return-object v0

    :cond_5
    invoke-static {}, Landroid/app/ActivityThread;->currentApplication()Landroid/app/Application;

    move-result-object v1

    new-instance v0, Lcom/android/systemui/thunder/BatteryIconView;

    invoke-direct {v0, v1}, Lcom/android/systemui/thunder/BatteryIconView;-><init>(Landroid/content/Context;)V

    sput-object v0, Lcom/android/systemui/thunder/ThunderRenderer;->sView:Lcom/android/systemui/thunder/BatteryIconView;

    invoke-virtual {v0}, Lcom/android/systemui/thunder/BatteryIconView;->startExternal()V

    return-object v0
.end method

.method public static width()F
    .registers 3

    :try_start_0
    sget-object v0, Lcom/android/systemui/thunder/ThunderRenderer;->sTick:Landroidx/compose/runtime/MutableState;

    invoke-interface {v0}, Landroidx/compose/runtime/State;->getValue()Ljava/lang/Object;

    const-string v0, "bw"

    const/4 v1, 0x0

    invoke-static {v0, v1, v1, v1}, Lcom/android/systemui/thunder/ThunderHooks;->battery(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;

    move-result-object v0

    instance-of v1, v0, Ljava/lang/Float;

    if-eqz v1, :cond_17

    check-cast v0, Ljava/lang/Float;

    invoke-virtual {v0}, Ljava/lang/Float;->floatValue()F

    move-result v0

    return v0

    :cond_17
    sget v1, Lcom/android/systemui/thunder/ThunderRenderer;->raw:I

    invoke-static {v1}, Ljava/lang/String;->valueOf(I)Ljava/lang/String;

    move-result-object v1

    const-string v2, "ThunderRenderer"

    invoke-static {v2, v1}, Landroid/util/Log;->e(Ljava/lang/String;Ljava/lang/String;)I

    invoke-static {}, Lcom/android/systemui/thunder/ThunderRenderer;->view()Lcom/android/systemui/thunder/BatteryIconView;

    move-result-object v0

    sget v1, Lcom/android/systemui/thunder/ThunderRenderer;->raw:I

    invoke-virtual {v0, v1}, Lcom/android/systemui/thunder/BatteryIconView;->setStyleRaw(I)V

    const/4 v1, 0x0

    invoke-virtual {v0, v1, v1}, Landroid/view/View;->measure(II)V

    invoke-virtual {v0}, Landroid/view/View;->getMeasuredWidth()I

    move-result v0

    int-to-float v0, v0
    :try_end_34
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_34} :catch_35

    return v0

    :catch_35
    move-exception v0

    invoke-static {v0}, Landroid/util/Log;->getStackTraceString(Ljava/lang/Throwable;)Ljava/lang/String;

    move-result-object v0

    const-string v1, "ThunderRenderer"

    invoke-static {v1, v0}, Landroid/util/Log;->e(Ljava/lang/String;Ljava/lang/String;)I

    const/4 v0, 0x0

    return v0
.end method
