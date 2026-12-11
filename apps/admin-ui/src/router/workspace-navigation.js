export const merchantWorkspaceName = '珍会玩 · 商家工作台';

const platformSections = [
    {title: '平台总览', icon: 'studio-home', urls: ['platform/overview'], standalone: true},
    {
        title: '商家管理员',
        icon: 'studio-user',
        urls: ['platform/merchant-accounts'],
        standalone: true,
    },
    {title: '系统监控', icon: 'studio-settings', urls: ['platform/monitor'], standalone: true},
    {title: '版本与更新', icon: 'studio-order', urls: ['platform/releases'], standalone: true},
    {title: '系统维护', icon: 'studio-settings', urls: ['platform/resources', 'platform/backups']},
    {title: '系统日志', icon: 'studio-order', urls: ['platform/logs'], standalone: true},
    {title: '环境与服务配置', icon: 'studio-settings', urls: ['platform/service-settings'], standalone: true},
];

const merchantSections = [
    {
        title: '商品管理',
        icon: 'studio-box',
        urls: [
            'mall/goods',
            'mall/category',
            'mall/brand',
            'mall/attribute',
            'mall/attributecategory',
            'mall/specification',
            'mall/comment',
            'mall/goodsissue',
            'mall/goods-recycle',
        ],
    },
    {title: 'DIY材料管理', icon: 'studio-box', urls: ['custom/component-stock']},
    {title: 'DIY定制管理', icon: 'diamond', urls: ['custom/requests', 'custom/configuration']},
    {
        title: '订单与制作',
        icon: 'studio-order',
        urls: ['mall/order', 'custom/work-order', 'mall/shipping'],
    },
    {
        title: '客户与会员',
        icon: 'studio-user',
        urls: ['mall/merchant-insights', 'mall/customers', 'mall/customer-tiers', 'mall/coupon'],
    },
    {
        title: '客户与售后',
        icon: 'studio-support',
        urls: [
            'mall/aftercare',
            'mall/aftersale',
            'mall/refund',
            'mall/feedback',
            'mall/helptype',
            'mall/helpissue',
        ],
    },
    {
        title: '灵感管理',
        icon: 'studio-community',
        urls: ['community/inspiration', 'community/posts'],
    },
    {
        title: '系统设置',
        icon: 'studio-settings',
        urls: [
            'sys/user',
            'sys/role',
            'merchant/storefront',
            'merchant/contact',
            'merchant/legal',
            'sys/log',
            'sys/config',
            'sys/dict',
            'sys/dictgroup',
            'sys/smslog',
            'oss/oss',
        ],
    },
];

const labels = {
    'sys/user': '员工账号',
    'sys/role': '岗位与权限',
    'sys/log': '操作日志',
    'mall/goods': '商品列表',
    'mall/order': '全部订单',
    'mall/specification': '规格名称管理',
    'mall/comment': '商品评价',
    'mall/coupon': '优惠券与新人活动',
    'mall/customers': '客户列表',
    'mall/feedback': '客户反馈',
    'custom/component-stock': '材料库存',
    'merchant/contact': '客服设置',
    'community/posts': '灵感内容审核',
    'platform/resources': '资源管理',
    'platform/backups': '数据备份',
};

const pageIcons = {
    'sys/user': 'studio-user',
    'sys/role': 'studio-shield',
};

/** 展开服务端已授权菜单, 保留原路由标识和来源. */
export function authorizedPages(menus) {
    return menus.flatMap((menu) => {
        const own = menu.url ? [{...menu, url: menu.url.replace(/^\//, '')}] : [];
        return own.concat(authorizedPages(menu.list || []));
    });
}

/** 为已授权页面提供名称和分组, 隐藏入口仍能按原权限直达. */
export function pagePresentation(page) {
    const section = (page.url.startsWith('platform/') ? platformSections : merchantSections).find(
        ({urls}) => urls.includes(page.url)
    );
    return {
        title: labels[page.url] || page.name,
        group: section?.standalone ? undefined : section?.title,
        icon: pageIcons[page.url] || section?.icon,
    };
}

/** 从当前账号的菜单生成工作室导航, 去掉空分组. */
export function workspaceGroups(menus) {
    const pages = new Map(authorizedPages(menus).map((page) => [page.url, page]));
    if (pages.has('platform/releases')) {
        for (const url of ['platform/resources', 'platform/backups']) pages.set(url, {url});
    }
    const ordered = pages.has('platform/overview') ? platformSections : merchantSections;
    return ordered
        .map((section) => ({
            ...section,
            pages: section.urls
                .filter((url) => pages.has(url))
                .map((url) => ({
                    name: url.replace('/', '-'),
                    title: pagePresentation(pages.get(url)).title,
                })),
        }))
        .filter((section) => section.pages.length);
}
