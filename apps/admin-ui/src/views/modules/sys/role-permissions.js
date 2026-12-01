import {pagePresentation, workspaceGroups} from '@/router/workspace-navigation';

const subjects = {
    'mall/goods': '商品',
    'mall/order': '订单',
    'mall/goods-recycle': '商品回收站',
    'mall/refund': '退款',
    'mall/aftersale': '售后',
    'mall/feedback': '客户反馈',
    'mall/customers': '客户列表',
    'mall/customer-tiers': '会员等级',
    'mall/merchant-insights': '经营统计',
    'merchant/contact': '客服资料',
    'mall/specification': '商品规格',
    'custom/component-stock': '材料库存',
    'community/posts': '灵感内容',
    'oss/oss': '上传文件',
};

const actionNames = {
    新增: '新增',
    修改: '编辑',
    删除: '删除',
    查看: '查看',
};

const permissionNames = {
    'mall:goods:recycle:delete': '永久删除商品',
    'mall:order:ship': '订单发货',
    'mall:refund:review': '审核退款',
    'mall:refund:execute': '执行退款',
    'mall:refund:retry': '重试退款',
    'mall:refund:reconcile': '对账并更新退款状态',
    'custom:work-order:update': '更新生产工单状态',
    'custom:stock:update': '编辑材料库存',
    'community:post:moderate': '审核与下架灵感内容',
};

const retiredActions = new Set(['mall:order:save', 'mall:order:update', 'mall:order:delete']);

/** 沿用侧栏业务分类, 将服务端授权目录转换为可勾选的中文权限. */
export function rolePermissionGroups(catalog) {
    const pages = new Map(
        catalog
            .filter((item) => item.url)
            .map((item) => [item.menuId, {...item, url: item.url.replace(/^\//, '')}])
            .filter(
                ([, page]) =>
                    /^(?:mall|custom|community|merchant)\//.test(page.url) || page.url === 'oss/oss'
            )
    );
    const groups = new Map(workspaceGroups(catalog).map(({title}) => [title, []]));
    for (const item of catalog) {
        if (!item.perms || retiredActions.has(item.perms)) {
            continue;
        }
        const page = pages.get(item.url ? item.menuId : item.parentId);
        if (!page || (!item.url && item.perms === page.perms)) {
            continue;
        }
        const {title, group} = pagePresentation(page);
        const subject = subjects[page.url] || title.replace(/管理$/, '');
        const label = item.url
            ? '查看' + subject
            : permissionNames[item.perms] ||
              (actionNames[item.name] ? actionNames[item.name] + subject : item.name);
        if (groups.has(group) && /[\u3400-\u9fff]/.test(label) && !/\w+:\w+:/.test(label)) {
            groups.get(group).push({
                menuId: item.menuId,
                label,
                actions: item.perms.split(',').map((action) => action.trim()),
            });
        }
    }
    return Array.from(groups, ([title, items]) => ({title, items})).filter(
        ({items}) => items.length
    );
}

export const roleSuggestions = [
    {
        name: '商品运营',
        actions: [
            'mall:goods:list',
            'mall:goods:info',
            'mall:goods:save',
            'mall:goods:update',
            'custom:stock:list',
            'custom:stock:update',
            'custom:config:list',
            'custom:config:update',
        ],
    },
    {
        name: '定制设计',
        actions: [
            'custom:config:list',
            'custom:config:update',
            'custom:request:list',
            'custom:request:review',
        ],
    },
    {
        name: '定制报价',
        actions: [
            'custom:request:list',
            'custom:request:quote',
            'mall:care:list',
            'mall:care:quote',
        ],
    },
    {
        name: '制作',
        actions: [
            'custom:work-order:list',
            'custom:work-order:update',
            'custom:work-order:materials',
        ],
    },
    {
        name: '质检',
        actions: [
            'custom:work-order:list',
            'custom:work-order:quality',
            'mall:care:list',
            'mall:care:quality',
        ],
    },
    {
        name: '发货',
        actions: [
            'mall:order:list',
            'mall:order:info',
            'mall:order:ship',
            'mall:shipping:list',
            'mall:shipping:info',
            'mall:care:list',
            'mall:care:ship',
        ],
    },
    {
        name: '客服',
        actions: [
            'mall:customer:list',
            'mall:customer:info',
            'mall:aftersale:list',
            'mall:aftersale:register',
            'mall:aftersale:handle',
            'mall:care:list',
            'mall:care:process',
            'mall:feedback:list',
            'mall:feedback:update',
        ],
    },
    {
        name: '财务退款',
        actions: [
            'mall:refund:list',
            'mall:refund:review',
            'mall:refund:execute',
            'mall:refund:retry',
            'mall:refund:reconcile',
        ],
    },
    {
        name: '灵感运营',
        actions: [
            'community:post:list',
            'community:post:moderate',
            'community:inspiration:list',
            'community:inspiration:curate',
            'community:inspiration:publish',
        ],
    },
];

/** 只选择商家可分配且每项动作均获推荐的菜单, 不展开混在同一节点的敏感操作. */
export function suggestedRoleMenus(groups, name) {
    const actions = new Set(roleSuggestions.find((entry) => entry.name === name)?.actions || []);
    return groups
        .flatMap((group) => group.items)
        .filter((item) => item.actions.every((action) => actions.has(action)))
        .map((item) => item.menuId);
}
