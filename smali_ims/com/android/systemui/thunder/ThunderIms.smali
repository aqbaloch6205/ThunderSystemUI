.class public final Lcom/android/systemui/thunder/ThunderIms;
.super Ljava/lang/Object;

# Self contained: loads the Thunder SystemUI app's SysUiBridge itself (same way ThunderHooks does), so ThunderHooks.smali
# does not have to change. Any failure is swallowed: the ROM's own icon stays.

.field private static fn:Ljava/util/function/Function;

.method private constructor <init>()V
    .registers 1
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V
    return-void
.end method

# Called right after the ROM bound the IMS icon (VoLTE / VoNR / VoWiFi) into the ImageView.
.method public static after(Lcom/android/systemui/common/shared/model/Icon;Landroid/widget/ImageView;)V
    .locals 5

    :try_start
    sget-object v0, Lcom/android/systemui/thunder/ThunderIms;->fn:Ljava/util/function/Function;

    if-nez v0, :have

    invoke-virtual {p1}, Landroid/widget/ImageView;->getContext()Landroid/content/Context;

    move-result-object v1

    const-string v2, "com.thunder.systemui"

    const/4 v3, 0x3

    invoke-virtual {v1, v2, v3}, Landroid/content/Context;->createPackageContext(Ljava/lang/String;I)Landroid/content/Context;

    move-result-object v1

    invoke-virtual {v1}, Landroid/content/Context;->getClassLoader()Ljava/lang/ClassLoader;

    move-result-object v1

    const-string v2, "com.thunder.systemui.hook.SysUiBridge"

    invoke-virtual {v1, v2}, Ljava/lang/ClassLoader;->loadClass(Ljava/lang/String;)Ljava/lang/Class;

    move-result-object v1

    invoke-virtual {v1}, Ljava/lang/Class;->newInstance()Ljava/lang/Object;

    move-result-object v1

    check-cast v1, Ljava/util/function/Function;

    sput-object v1, Lcom/android/systemui/thunder/ThunderIms;->fn:Ljava/util/function/Function;

    move-object v0, v1

    :have
    const/4 v1, 0x3

    new-array v1, v1, [Ljava/lang/Object;

    const/4 v2, 0x0

    const-string v3, "ims"

    aput-object v3, v1, v2

    const/4 v2, 0x1

    aput-object p0, v1, v2

    const/4 v2, 0x2

    aput-object p1, v1, v2

    invoke-interface {v0, v1}, Ljava/util/function/Function;->apply(Ljava/lang/Object;)Ljava/lang/Object;
    :try_end
    .catch Ljava/lang/Throwable; {:try_start .. :try_end} :fail

    :fail
    return-void
.end method
