import cookie from '@/utils/cookie';

const sent = new Map();
const routes = new Set(['platform', 'sys', 'mall', 'community', 'custom']);
let version = 'unknown';

/** 从静态发行元数据读取版本, 捕获固定类型的后台异常. */
export function registerClientDiagnostics(app) {
    window
        .fetch('/release.json', {cache: 'no-store'})
        .then((response) => response.json())
        .then((release) => {
            if (/^[0-9]{1,6}(?:\.[0-9]{1,6}){2}$/.test(release.version)) {
                version = release.version;
            }
        })
        .catch(() => {});
    app.config.errorHandler = () => recordClientDiagnostic('js-error');
    window.addEventListener(
        'error',
        (event) => {
            recordClientDiagnostic(event.error ? 'js-error' : 'resource-error');
        },
        true
    );
    window.addEventListener('unhandledrejection', () => recordClientDiagnostic('promise-error'));
}

/** 上报白名单分类及可选请求编号, 不读取异常文本和页面参数. */
export function recordClientDiagnostic(kind, trace = '') {
    const token = cookie.get('token');
    if (!token) {
        return;
    }
    const module = window.location.hash.match(/^#\/?([a-z]+)(?:[-/]|$)/)?.[1];
    const route = routes.has(module) ? module : 'other';
    const key = kind + ':' + route;
    const now = Date.now();
    if (now - (sent.get(key) || 0) < 60000) {
        return;
    }
    sent.set(key, now);
    window
        .fetch(window.SITE_CONFIG.baseUrl + '/client-diagnostic', {
            method: 'POST',
            headers: {'Content-Type': 'application/json', token},
            body: JSON.stringify({
                kind,
                route,
                version,
                environment: 'web',
                trace: /^[0-9a-f]{32}$/.test(trace) ? trace : '',
            }),
            signal: window.AbortSignal.timeout(5000),
        })
        .catch(() => {});
}
