const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {join} = require('node:path');

const script = readFileSync(join(__dirname, '../../apps/admin-ui/static/maintenance/progress-model.js'));
const model = import('data:text/javascript;base64,' + script.toString('base64'));

test('仅当前标签跟踪的成功任务允许刷新后台', async () => {
    const {shouldRefreshConsole} = await model;
    const finished = {id: 'task-a', status: 'SUCCEEDED'};
    assert.equal(shouldRefreshConsole(finished, 'task-a'), true);
    assert.equal(shouldRefreshConsole(finished, ''), false);
    assert.equal(shouldRefreshConsole(finished, 'task-b'), false);
    assert.equal(shouldRefreshConsole({id: 'task-a', status: 'RESTORED'}, 'task-a'), false);
    assert.equal(shouldRefreshConsole(undefined, 'task-a'), false);
});

test('未完成任务保留实际阶段及未知结束时间', async () => {
    const {timeline} = await model;
    const stage = {stage: 'MIGRATING', status: 'RUNNING', time: '2026-12-01T02:00:00Z'};
    const events = timeline({status: 'RUNNING', events: [stage]});
    assert.equal(events[0].stage, 'MIGRATING');
    assert.equal(events[0].end, null);
    assert.equal(events[0].failed, false);
});

test('阶段与状态译名不重复且保持恢复提示', async () => {
    const {progressLabel, stageText} = await model;
    assert.equal(stageText('SUCCEEDED', 'SUCCEEDED'), progressLabel('SUCCEEDED'));
    assert.equal(
        stageText('RECOVERY_FAILED', 'FAILED', true),
        progressLabel('RECOVERY_FAILED') + ' · 需要人工恢复'
    );
});
