Component({
    properties: {
        subtitle: String,
        brandName: {type: String, value: '珍会玩'},
        logo: String,
        shop: Boolean,
        cartCount: Number,
    },
    data: {
        top: 20,
        height: 44,
        capsuleSpace: 100,
        showSubtitle: true,
    },
    lifetimes: {
        /** 按原生微信胶囊留出右侧空间, 小屏优先保留品牌及可操作入口. */
        attached() {
            const screen = wx.getWindowInfo ? wx.getWindowInfo() : wx.getSystemInfoSync();
            const menu = wx.getMenuButtonBoundingClientRect?.();
            const status = screen.statusBarHeight || 20;
            const hasCapsule = menu?.height > 0 && menu.left > 0;
            const top = hasCapsule ? Math.max(status, menu.top - 5) : status;
            const capsuleSpace = hasCapsule ? Math.max(0, screen.windowWidth - menu.left + 4) : 100;
            this.setData({
                top,
                height: hasCapsule ? Math.max(44, menu.height + 10) : 44,
                capsuleSpace,
                showSubtitle: screen.windowWidth - capsuleSpace >= (this.data.shop ? 275 : 220),
            });
        },
    },
});
