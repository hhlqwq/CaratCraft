import {reactive, watch} from 'vue';
import {ElMessage, ElMessageBox} from 'element-plus';
import {useRoute} from 'vue-router';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';
import {notifyDashboardChange} from '@/utils/dashboard-summary';

const permissions = {
    custom: [
        ['custom:request:list', 'custom:request:review'],
        ['custom:request:list', 'custom:request:quote'],
    ],
    contacts: [['mall:order:list', 'mall:order:info', 'mall:order:save']],
    work: [
        ['custom:work-order:list', 'custom:work-order:update'],
        ['custom:work-order:list', 'custom:work-order:quality'],
    ],
    shipping: [['mall:order:list', 'mall:order:ship']],
    refunds: ['review', 'execute', 'retry', 'reconcile'].map((key) => ['mall:refund:list', 'mall:refund:' + key]),
    support: [['mall:aftersale:list', 'mall:aftersale:handle']],
    care: ['process', 'ship'].map((key) => ['mall:care:list', 'mall:care:' + key]),
    community: [['community:post:list', 'community:post:moderate']],
    stock: [['custom:stock:list', 'custom:stock:update']],
    feedback: [['mall:feedback:list', 'mall:feedback:update']],
};

/** 界面只展示符合岗位的操作, 接口继续检查员工及工作室. */
export function useReminderQueue(group, pending) {
    const route = useRoute();
    const initialMode = pending ? () => pending(route) : () => Boolean(route.query.todo);
    const startsPending = initialMode();
    const queue = reactive({
        enabled: permissions[group].some((set) => set.every(isAuth)),
        mode: 'ALL',
        busy: false,
        error: '',
        selected: [],
        active: false,
        total: 0,
        setMode,
        select,
        read,
        readOne,
        change,
    });
    if (queue.enabled && startsPending) {setMode('PENDING');}
    watch(() => [route.name, route.query.todo, route.query.intentStatus], () => {
        setMode(initialMode() ? 'PENDING' : 'ALL');
    }, {flush:'sync'});

    /** 切换时清除旧页勾选, 全部业务视图沿用原筛选. */
    function setMode(mode) {
        queue.mode = queue.enabled ? mode : 'ALL';
        queue.active = queue.mode !== 'ALL';
        queue.selected = [];
        queue.error = '';
        queue.total = 0;
    }

    /** 查找当前页明确勾选的业务记录. */
    function select(row, checked) {
        const target = row.reminder;
        queue.selected = queue.selected.filter((current) => current.id !== target.id);
        if (checked) {queue.selected.push(target);}
    }

    /** 与原业务列表各自鉴权, 待办只用服务端返回编号缩小业务查询. */
    async function read(page, size, load, id = 'id') {
        const mode = queue.mode;
        if (!queue.enabled) {return load({page, limit:size});}
        let result;
        let states;
        if (mode === 'ALL') {
            result = await load({page, limit:size});
            const ids = result.records.map((row) => row[id]).filter(Boolean);
            states = ids.length ? await request({params:{mode, ids:ids.join(',')}}).catch((failure) => {
                queue.error = failure.message;
                return {rows:[]};
            }) : {rows:[]};
        } else {
            states = await request({params:{mode, page, size}});
            const ids = [...new Set(states.rows.map((item) => item.id))];
            result = ids.length ? await load({page:1, limit:size, reminderIds:ids.join(',')}) : {records:[]};
        }
        const byId = groupReminders(states.rows);
        if (queue.mode === mode) {
            queue.selected = [];
            queue.total = mode === 'ALL' ? 0 : states.total;
        }
        return {
            records: result.records.map((row) => ({...row, reminder:byId.get(String(row[id])) || null})),
            total: mode === 'ALL' ? result.total : states.total,
            page,
        };
    }

    /** 详情只查询本人当前修订, 不依赖原列表的分页、筛选及缓存. */
    async function readOne(id, revision) {
        if (!queue.enabled || !id) {return null;}
        const {rows} = await request({params:{mode:'ALL', ids:String(id)}});
        const matching = rows.filter((item) => String(item.revision) === String(revision));
        return groupReminders(matching).get(String(id)) || null;
    }

    /** 详情和列表按同一业务行合并多阶段的个人提醒. */
    function groupReminders(rows) {
        const byId = new Map();
        for (const {id: key, kind, revision, ignored} of rows) {
            const target = byId.get(String(key)) || {id:key, state:'IGNORED', actions:[]};
            const hidden = ignored === true || Number(ignored) === 1;
            if (!hidden) {target.state = 'PENDING';}
            if (!target.actions.some((item) => item.kind === kind && item.revision === revision)) {
                target.actions.push({id:key, kind, revision, ignored:hidden});
            }
            byId.set(String(key), target);
        }
        return byId;
    }

    /** 单条、勾选和整个业务队列使用相同的忽略及恢复操作. */
    async function change({row, all = false, quiet = false} = {}) {
        if (queue.busy || !queue.enabled) {return false;}
        const targets = row ? [row] : queue.selected;
        const ignore = (row ? row.state : queue.mode) === 'PENDING';
        if (!all && !targets.length) {return false;}
        const label = ignore ? '忽略' : '恢复';
        queue.busy = true;
        if (all && !await ElMessageBox.confirm(
            '将' + label + '当前业务的全部个人提醒，包含其他分页和筛选之外的记录。',
            label + '全部提醒',
            {confirmButtonText:label + '全部', cancelButtonText:'取消'}
        ).then(() => true, () => false)) {
            queue.busy = false;
            return false;
        }
        queue.error = '';
        try {
            const actions = all ? [] : targets.flatMap((target) => target.actions.filter((item) => item.ignored !== ignore)
                .map(({id, kind, revision}) => ({id, kind, revision})));
            const outcome = await request({method:'post', data:{ignore, all, targets:actions}});
            if (outcome) {
                if (!quiet && outcome.updated) {ElMessage.success(label + '操作完成');}
                else if (!quiet) {ElMessage.info('没有需要' + label + '的有效提醒');}
                notifyDashboardChange();
                return true;
            }
        } catch (failure) {
            queue.error = failure.message;
        } finally {
            queue.busy = false;
        }
        return false;
    }

    /** 返回统一的提醒响应及可显示的失败原因. */
    async function request(options) {
        try {
            const {data} = await http({url:'/mall/dashboard/reminders/queue/' + group,
                loading:false, showError:false, ...options});
            if (data?.code !== 0) {throw new Error(data?.msg || '提醒暂时不可用');}
            return data.data;
        } catch (failure) {
            throw new Error(failure.response?.data?.msg || failure.message || '提醒暂时不可用', {cause:failure});
        }
    }

    return queue;
}
