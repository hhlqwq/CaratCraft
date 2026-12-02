import {
    activeTaskKey,
    shouldRefreshConsole,
    elapsed,
    eventTime,
    progressLabel,
    progressMessage,
    timeline,
    upgradeSteps,
    recoverySteps,
} from './progress-model.js';

const state = document.getElementById('state');
const timing = document.getElementById('timing');
const rows = document.getElementById('events');
const work = document.getElementById('work');
const warnings = document.getElementById('warnings');
const reload = document.getElementById('reload');
const back = document.getElementById('back');
const terminal = ['SUCCEEDED', 'FAILED', 'FAILED_RECOVERED', 'RESTORED', 'VALIDATION_FAILED'];
const activeId = sessionStorage.getItem(activeTaskKey);
let successTimer;
let job;
let connection = '';

/** 入口不依赖Vue或登录接口, 仅渲染服务端真实状态. */
function render() {
    const error = job?.recoveryRequired;
    const complete = shouldRefreshConsole(job, activeId);
    state.dataset.tone =
        error || ['FAILED', 'VALIDATION_FAILED'].includes(job?.status) ? 'error' : 'normal';
    reload.hidden = !complete;
    back.hidden = !terminal.includes(job?.status) && job?.status !== 'VALIDATED' && !connection;
    if (complete && !successTimer) {
        successTimer = setTimeout(returnToConsole, 2500);
    }
    state.textContent =
        connection || (error ? progressLabel(job.stage) : progressLabel(job?.status));
    const events = timeline(job);
    const execution = events.findLast((event) =>
        ['QUEUED', 'RECOVERY_QUEUED'].includes(event.stage)
    );
    timing.textContent = events.length
        ? (execution ? '执行已耗时 ' : '上传及校验已耗时 ') +
          elapsed(
              execution?.time || events[0].time,
              terminal.includes(job.status) || job.status === 'VALIDATED' ? job.updatedAt : null
          )
        : '';
    work.hidden =
        !job ||
        terminal.includes(job.status) ||
        job.status === 'VALIDATED' ||
        job.status === 'WAITING';
    if (job?.work?.total) {
        const unit = {files: ' 个文件', bytes: ' 字节', migrations: ' 项迁移'}[job.work.unit] || '';
        timing.textContent += ' · ' + job.work.completed + ' / ' + job.work.total + unit;
        work.max = job.work.total;
        work.value = job.work.completed;
    } else {
        work.removeAttribute('value');
    }
    const elements = events.map((event) => {
        const item = document.createElement('li');
        item.textContent =
            progressLabel(event.stage) +
            (event.failed ? ' · 失败' : event.end ? ' · 已结束' : ' · 执行中');
        item.dataset.state = event.end ? 'ended' : 'current';
        const detail = document.createElement('small');
        const explanation = progressMessage(event.message);
        detail.textContent = [
            eventTime(event.time),
            event.end && event.end !== event.time ? '结束 ' + eventTime(event.end) : '',
            event.end && event.end !== event.time ? '耗时 ' + event.duration : '',
            explanation !== progressLabel(event.stage) &&
            explanation !== progressLabel(event.status)
                ? explanation
                : '',
        ]
            .filter(Boolean)
            .join(' · ');
        item.append(detail);
        return item;
    });
    const steps =
        execution?.stage === 'RECOVERY_QUEUED' || recoverySteps.includes(job?.stage)
            ? recoverySteps
            : upgradeSteps;
    const index = steps.indexOf(job?.stage);
    if ((job?.status === 'RUNNING' && index >= 0) || job?.status === 'QUEUED') {
        for (const step of steps.slice(index + 1)) {
            const item = document.createElement('li');
            item.textContent = progressLabel(step);
            item.dataset.state = 'pending';
            elements.push(item);
        }
    }
    rows.replaceChildren(...elements);
    warnings.textContent = (job?.warnings || []).join('。');
    rows.querySelector('[data-state=current]')?.scrollIntoView({block: 'nearest'});
}

/** 断线后自动续读当前任务, 连接异常不改变后端任务状态. */
async function poll() {
    try {
        const response = await fetch('/maintenance-progress/status', {
            cache: 'no-store',
            signal: AbortSignal.timeout(7000),
        });
        if (response.status === 401) {
            connection = '进度凭证已失效，请登录管理后台，从版本与更新重新打开任务。';
        } else if (!response.ok) {
            throw new Error();
        } else {
            job = await response.json();
            connection = '';
        }
    } catch {
        connection = '连接暂时中断，正在重新连接维护服务…';
    }
    render();
    if (!terminal.includes(job?.status)) {
        setTimeout(poll, 1500);
    }
}

/** 清除本次跟踪标记, 当前标签替换为后台首页, 刷新时不会重放完成提示. */
function returnToConsole() {
    clearTimeout(successTimer);
    sessionStorage.removeItem(activeTaskKey);
    window.location.replace('/');
}

reload.addEventListener('click', returnToConsole);
back.addEventListener('click', () => sessionStorage.removeItem(activeTaskKey));
render();
poll();
