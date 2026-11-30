/* 使用生产包与本地夹具验证工作室导航, 不访问业务环境. */
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {start} = require('./serve-admin-ui-fixture.cjs');

/** 为非超管浏览器会话配置精确的后台返回菜单与动作权限. */
async function installIdentity(page, menus, permissions) {
    await page.route('**/fixture-api/sys/menu/nav', (route) =>
        route.fulfill({
            json: {
                code: 0,
                data: {
                    menuList: menus.map(([url, name], index) => ({menuId: index + 10, url, name})),
                    permissions,
                    dictList: [{code: 'SEX', value: '0', name: '保密'}],
                },
            },
        })
    );
    await page.route('**/fixture-api/sys/user/info', (route) =>
        route.fulfill({
            json: {code: 0, data: {userId: 'studio-fixture', userName: '隔离岗位员工'}},
        })
    );
}

/** 检查实际路由保护、无标签导航、列表参数恢复及免选机构开户页. */
async function main() {
    const {chromium} = require(
        require.resolve('playwright', {
            paths: [process.env.CARATCRAFT_NODE_MODULES || process.cwd()],
        })
    );
    const output = path.resolve(process.env.CARATCRAFT_SCREENSHOTS || '.tools/copyright/studio-ui');
    fs.mkdirSync(output, {recursive: true});
    const server = await start(0);
    const origin = 'http://127.0.0.1:' + server.address().port;
    let browser;
    try {
        browser = await chromium.launch({
            channel: process.env.CARATCRAFT_BROWSER_CHANNEL || 'msedge',
            headless: true,
        });
        const page = await browser.newPage({viewport: {width: 1440, height: 960}});
        const errors = [];
        page.on('pageerror', (error) => errors.push(error.message));
        await installIdentity(
            page,
            [
                ['mall/order', '订单管理'],
                ['custom/work-order', '生产工单'],
                ['gen/generator', '代码生成'],
            ],
            ['mall:order:list', 'mall:order:info', 'mall:order:ship', 'custom:work-order:list']
        );
        const order = {
            id: 77,
            orderSn: 'CC-STUDIO-77',
            orderStatus: 201,
            payStatus: 2,
            shippingStatus: 0,
            canReadDetails: true,
            canShip: true,
            actualPrice: '8.00',
        };
        await page.route('**/fixture-api/mall/order/list*', (route) =>
            route.fulfill({
                json: {code: 0, data: {records: [order], total: 40}},
            })
        );
        await page.route('**/fixture-api/mall/order/info/77', (route) =>
            route.fulfill({json: {code: 0, data: order}})
        );
        await page.route('**/fixture-api/mall/order/goods/77', (route) =>
            route.fulfill({json: {code: 0, data: []}})
        );
        await page.route('**/fixture-api/mall/dashboard/summary', (route) =>
            route.fulfill({
                json: {code: 0, data: {toShip: 3, workMaking: 0, refundReview: 8, goods: true}},
            })
        );
        await page.goto(origin + '/#/home');
        const workbench = page.locator('.merchant-home');
        await workbench.getByRole('button', {name: '待发货 3'}).waitFor();
        await workbench.getByRole('button', {name: '待制作 0'}).waitFor();
        assert.equal(await workbench.getByRole('button', {name: /退款|员工/}).count(), 0);
        assert.equal(await workbench.getByRole('link', {name: '商品列表'}).count(), 0);
        const nav = page.locator('.site-sidebar');
        const orders = nav.getByText('订单与制作', {exact: true});
        await orders.click();
        assert.equal(
            await nav
                .getByText(/系统设置|客户与会员|客户与售后|退款管理|代码生成|商品管理/)
                .count(),
            0
        );
        await nav.getByText('生产工单', {exact: true}).click();
        await page.waitForURL('**/#/custom-work-order');
        await nav.getByText('全部订单', {exact: true}).click();
        await page.getByPlaceholder('订单编号').fill('CC-STUDIO');
        await page.getByRole('button', {name: '查询', exact: true}).click();
        await page.waitForURL(/orderSn=CC-STUDIO/);
        await page.locator('.el-pager').getByText('2', {exact: true}).click();
        await page.waitForURL(/page=2/);
        await page.getByRole('button', {name: '查看', exact: true}).click();
        await page.waitForURL(/mall-order\/77/);
        await page.getByText('订单详情', {exact: true}).waitFor();
        await page.reload();
        await page.getByText('CC-STUDIO-77', {exact: true}).first().waitFor();
        await page.screenshot({path: path.join(output, 'after.png')});
        await page.getByRole('button', {name: '返回列表'}).click();
        await page.locator('.el-pager .is-active').filter({hasText: '2'}).waitFor();
        assert.equal(await page.getByPlaceholder('订单编号').inputValue(), 'CC-STUDIO');
        assert.equal(await page.locator('.site-content__wrapper .el-tabs__nav').count(), 0);
        await page.goBack();
        await page.waitForURL(/mall-order\/77/);
        await page.goForward();
        await page.waitForURL(/mall-order\?[^#]*page=2/);
        const restricted = await browser.newPage();
        await installIdentity(restricted, [['mall/order', '订单管理']], ['mall:order:list']);
        await restricted.goto(origin + '/#/mall-refund');
        await restricted.waitForURL('**/#/404');
        assert.deepEqual(errors, []);

        const moderator = await browser.newPage();
        await installIdentity(moderator, [['mall/comment', '评论管理']], ['mall:comment:list']);
        await moderator.goto(origin + '/#/home');
        const communityNav = moderator.locator('.site-sidebar');
        await communityNav.getByText('商品管理', {exact: true}).click();
        await communityNav.getByText('商品评价', {exact: true}).click();
        await moderator.waitForURL('**/#/mall-comment');

        const manager = await browser.newPage({viewport: {width: 1440, height: 960}});
        await installIdentity(
            manager,
            [
                ['mall/goods', '商品管理'],
                ['custom/component-stock', '组件库存'],
                ['custom/configuration', '定制配置'],
                ['mall/order', '订单管理'],
                ['custom/work-order', '生产工单'],
                ['mall/coupon', '优惠券管理'],
                ['mall/aftersale', '售后'],
                ['mall/refund', '退款管理'],
                ['community/posts', '社区管理'],
                ['sys/user', '管理员列表'],
                ['sys/role', '角色管理'],
                ['sys/log', '系统日志'],
            ],
            [
                'mall:goods:list',
                'mall:goods:save',
                'custom:stock:list',
                'custom:config:list',
                'mall:order:list',
                'custom:work-order:list',
                'mall:coupon:list',
                'mall:aftersale:list',
                'mall:refund:list',
                'community:post:list',
                'sys:user:list',
                'sys:user:save',
                'sys:role:list',
                'sys:role:select',
                'sys:log:list',
            ]
        );
        await manager.route('**/fixture-api/sys/role/select', (route) =>
            route.fulfill({json: {code: 0, data: []}})
        );
        await manager.route('**/fixture-api/sys/menu/list', (route) =>
            route.fulfill({
                json: {
                    code: 0,
                    data: [
                        {
                            menuId: 'goods',
                            url: 'mall/goods',
                            name: '商品管理',
                            perms: 'mall:goods:list',
                        },
                        {
                            menuId: 'goods-edit',
                            parentId: 'goods',
                            name: '修改',
                            perms: 'mall:goods:update',
                        },
                    ],
                },
            })
        );
        await manager.route('**/fixture-api/sys/user/list*', (route) =>
            route.fulfill({json: {code: 0, data: {records: [], total: 0}}})
        );
        await manager.route('**/fixture-api/mall/dashboard/summary', (route) =>
            route.fulfill({
                json: {
                    code: 0,
                    data: {
                        workReview: 0,
                        workMaking: 0,
                        workQuality: 0,
                        toShip: 0,
                        supportPending: 0,
                        stockOut: 0,
                        communityReview: 0,
                        refundReview: 0,
                        goods: true,
                        diy: true,
                        employees: true,
                        roles: true,
                    },
                },
            })
        );
        await manager.route('**/fixture-api/mall/goods/list*', (route) =>
            route.fulfill({json: {code: 0, data: {records: [], total: 0}}})
        );
        await manager.goto(origin + '/#/home');
        const sidebar = manager.locator('.site-sidebar');
        await sidebar.getByText('系统设置', {exact: true}).waitFor();
        assert.deepEqual(
            (
                await sidebar
                    .locator(
                        '.site-sidebar__menu > .el-menu-item, .site-sidebar__menu > li > .el-sub-menu__title'
                    )
                    .allTextContents()
            ).map((text) => text.trim()),
            [
                '工作台',
                '商品管理',
                'DIY材料管理',
                'DIY定制管理',
                '订单与制作',
                '客户与会员',
                '客户与售后',
                '灵感管理',
                '系统设置',
            ]
        );
        assert.equal(await manager.title(), '珍会玩 · 商家工作台');
        await manager.getByRole('button', {name: '待质检 0'}).waitFor();
        await manager.screenshot({
            path: path.join(output, 'workbench.png'),
            animations: 'disabled',
        });
        await manager.getByRole('link', {name: '商品列表', exact: true}).click();
        await manager.getByRole('heading', {name: '商品列表'}).waitFor();
        await manager.getByText('暂无数据', {exact: true}).waitFor();
        await manager.screenshot({path: path.join(output, 'products.png'), animations: 'disabled'});
        await sidebar.getByText('系统设置', {exact: true}).click();
        await sidebar.getByText('员工账号', {exact: true}).click();
        await manager.getByRole('button', {name: '新增', exact: true}).click();
        await manager.getByRole('heading', {name: '新建员工'}).waitFor();
        assert.equal(await manager.getByText('所属机构', {exact: true}).count(), 0);
        await manager.getByText('选择额外功能', {exact: true}).click();
        await manager.getByRole('option', {name: '编辑商品', exact: true}).waitFor();
        await manager.keyboard.press('Escape');
        await manager.screenshot({path: path.join(output, 'staff-after.png')});
        await manager.getByRole('button', {name: '返回列表'}).click();
        await manager.waitForURL('**/#/sys-user');
        await manager.getByRole('button', {name: '新增', exact: true}).click();
        await manager.getByPlaceholder('登录帐号').fill('changed');
        await manager.getByRole('button', {name: '返回列表'}).click();
        await manager.getByText('员工资料有未保存的修改，是否离开？').waitFor();
        await manager.getByRole('button', {name: '继续编辑'}).click();
        assert.equal(await manager.getByPlaceholder('登录帐号').inputValue(), 'changed');

        const platform = await browser.newPage({viewport: {width: 1440, height: 900}});
        await installIdentity(
            platform,
            [
                ['platform/overview', '平台总览'],
                ['platform/merchant-accounts', '商家管理员'],
                ['platform/monitor', '系统监控'],
                ['platform/releases', '版本与更新'],
                ['platform/logs', '系统日志'],
            ],
            ['platform:merchant:manage']
        );
        await platform.goto(origin + '/#/home');
        await platform.waitForURL('**/#/platform-overview');
        const platformNav = platform.locator('.site-sidebar');
        await platformNav.getByText('系统日志', {exact: true}).waitFor();
        assert.deepEqual(
            (await platformNav.locator('.site-sidebar__menu > li').allTextContents()).map((text) =>
                text.trim()
            ),
            ['平台总览', '商家管理员', '系统监控', '版本与更新', '系统日志']
        );
        assert.equal(await platform.title(), '平台总览 | CaratCraft · 平台管理');
        console.log('九组导航、授权待办及直达拦截、单页切换、列表恢复和编辑保护通过.');
    } finally {
        await browser?.close();
        await new Promise((resolve) => server.close(resolve));
    }
}

main().catch((error) => {
    console.error(error);
    process.exitCode = 1;
});
