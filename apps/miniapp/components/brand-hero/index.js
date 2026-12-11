Component({
    properties: {
        photo: String,
        title: String,
        secondLine: String,
        subtitle: String,
        tall: Boolean,
        side: Boolean,
        alignment: {type:String, value:'LEFT'},
    },
    data: {photoFailed: false},
    observers: {
        /** 更换轮播素材后恢复图片加载. */
        photo() {
            this.setData({photoFailed: false});
        },
    },
    methods: {
        /** 图片异常时保留文案、对比度及实际操作入口. */
        photoError() {
            this.setData({photoFailed: true});
        },
    },
});
