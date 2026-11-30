import {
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
let job;
let connection = '';

/** 入口不依赖Vue或登录接口, 仅渲染服务端真实状态. */
function render() {
    const terminal = ['SUCCEEDED', 'FAILED', 'FAILED_RECOVERED', 'RESTORED', 'VALIDATION_FAILED'];
    const error = job?.recoveryRequired;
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
        const detail = document.createElement('small');
        detail.textContent =
            eventTime(event.time) +
            ' 至 ' +
            eventTime(event.end) +
            ' · ' +
            event.duration +
            ' · ' +
            progressMessage(event.message);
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
            item.textContent = progressLabel(step) + ' · 等待中';
            elements.push(item);
        }
    }
    rows.replaceChildren(...elements);
    warnings.textContent = (job?.warnings || []).join('。');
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
            connection = job.status === 'SUCCEEDED' ? '升级成功，请重新加载管理后台。' : '';
        }
    } catch {
        connection = '连接暂时中断，正在重新连接维护服务…';
    }
    render();
    setTimeout(poll, 1500);
}

render();
poll();
