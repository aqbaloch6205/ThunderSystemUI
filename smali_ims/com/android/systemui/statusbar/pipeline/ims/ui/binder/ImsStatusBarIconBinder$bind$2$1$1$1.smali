# classes2.dex

.class public final Lcom/android/systemui/statusbar/pipeline/ims/ui/binder/ImsStatusBarIconBinder$bind$2$1$1$1;
.super Ljava/lang/Object;
.source "go/retraceme 09d9270287502242d33a43955a322e6b5a29e7c2fc3250ba70552b9861814b38"

# interfaces
.implements Lkotlinx/coroutines/flow/FlowCollector;


# instance fields
.field public synthetic $view:Lcom/android/systemui/statusbar/pipeline/shared/ui/view/SingleBindableStatusBarIconView;


# virtual methods
.method public final emit(Ljava/lang/Object;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;
    .registers 3

    check-cast p1, Lcom/android/systemui/common/shared/model/Icon;

    iget-object p0, p0, Lcom/android/systemui/statusbar/pipeline/ims/ui/binder/ImsStatusBarIconBinder$bind$2$1$1$1;->$view:Lcom/android/systemui/statusbar/pipeline/shared/ui/view/SingleBindableStatusBarIconView;

    iget-object p0, p0, Lcom/android/systemui/statusbar/pipeline/shared/ui/view/SingleBindableStatusBarIconView;->iconView:Landroid/widget/ImageView;

    const/4 p2, 0x0

    if-nez p1, :cond_11

    if-eqz p0, :cond_c

    goto :goto_d

    :cond_c
    move-object p0, p2

    :goto_d
    invoke-virtual {p0, p2}, Landroid/widget/ImageView;->setImageDrawable(Landroid/graphics/drawable/Drawable;)V

    goto :goto_18

    :cond_11
    if-eqz p0, :cond_14

    goto :goto_15

    :cond_14
    move-object p0, p2

    :goto_15
    invoke-static {p1, p0}, Lcom/android/systemui/common/ui/binder/IconViewBinder;->bind(Lcom/android/systemui/common/shared/model/Icon;Landroid/widget/ImageView;)V

    invoke-static {p1, p0}, Lcom/android/systemui/thunder/ThunderIms;->after(Lcom/android/systemui/common/shared/model/Icon;Landroid/widget/ImageView;)V

    :goto_18
    sget-object p0, Lkotlin/Unit;->INSTANCE:Lkotlin/Unit;

    return-object p0
.end method
