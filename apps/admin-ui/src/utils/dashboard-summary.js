import http from '@/utils/httpRequest';

let pending;

/** 工作台和导航同时刷新时共用同一请求, 完成后下次仍读取实时数量. */
export function loadDashboardSummary() {
    if (!pending) {
        pending = http({url: '/mall/dashboard/summary', method: 'get', loading: false, showError: false})
            .then(({data}) => {
                if (data?.code !== 0) throw new Error(data?.msg || '业务待办读取失败');
                return data.data || {};
            })
            .finally(() => { pending = null; });
    }
    return pending;
}
