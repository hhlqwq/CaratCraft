Component({
    properties: {
        kind: {type: String, value: 'notice'},
        title: {type: String, value: ''},
        detail: {type: String, value: ''},
        action: {type: String, value: ''},
    },
    methods: {
        /** 由使用页面决定下一步操作, 状态组件不发请求. */
        activate() {
            if (this.data.kind === 'login') {
                wx.navigateTo({url: '/pages/auth/btnAuth/btnAuth?returnToPage=1'});
                return;
            }
            this.triggerEvent('action');
        },
    },
});
