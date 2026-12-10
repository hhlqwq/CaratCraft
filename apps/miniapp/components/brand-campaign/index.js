Component({
    properties: {slides: Array, tall: Boolean},
    data: {current: 0, active: 0},
    observers: {
        /** 发布列表缩短时保留仍有效的当前页. */
        slides(slides) {
            if (this.data.active >= slides.length) this.setData({current: 0, active: 0});
            this.schedule();
        },
    },
    pageLifetimes: {
        /** 仅页面可见时播放. */
        show() {
            this.visible = true;
            this.schedule();
        },
        /** 切页后停止播放, 保留当前位置. */
        hide() {
            this.visible = false;
            clearTimeout(this.resume);
        },
    },
    lifetimes: {
        /** 首次挂载时开始空闲计时, 异步轮播数据到达后重新计算. */
        attached() {
            this.visible = true;
            this.schedule();
        },
        /** 清理轮播定时器. */
        detached() {
            this.visible = false;
            clearTimeout(this.resume);
        },
    },
    methods: {
        /** 保持原生滑动过程中 swiper 属性稳定, 仅在空闲时主动切换. */
        schedule(delay = 5000) {
            clearTimeout(this.resume);
            if (!this.visible || this.data.slides.length < 2) return;
            this.resume = setTimeout(() => {
                const next = (this.data.active + 1) % this.data.slides.length;
                this.setData({current: next, active: next});
                this.schedule();
            }, delay);
        },
        /** 手指放下时只停计时器, 不修改轮播属性. */
        hold() {
            clearTimeout(this.resume);
        },
        /** 手势或点按后留出阅读时间. */
        pause() {
            this.schedule(8000);
        },
        /** 从微信轮播组件同步当前页. */
        change(event) {
            const {current, source} = event.detail;
            this.setData(source === 'touch' ? {current, active: current} : {active: current});
        },
        /** 手动切到指定画面. */
        choose(event) {
            this.pause();
            const index = Number(event.currentTarget.dataset.index);
            if (!Number.isInteger(index) || index < 0 || index >= this.data.slides.length) return;
            this.setData({current: index, active: index});
        },
        /** 仅把预先声明的目标交给两页已有导航逻辑. */
        action(event) {
            this.pause();
            this.triggerEvent('action', event.currentTarget.dataset);
        },
    },
});
