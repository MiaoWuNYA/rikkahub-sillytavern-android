// node --experimental-default-type=module --test tools/tavern-variable-bridge.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { updateVariablesWith } from '../app/src/main/assets/st-runtime/shims/variable-shims.js';

const source = readFileSync(new URL('../app/src/main/assets/st-runtime/runtime.js', import.meta.url), 'utf8');
// Use the runtime's real state, refresh and save functions without loading the Android WebView.
const runtime = source.slice(source.indexOf('const state = {\n    chat:'), source.indexOf('const POPUP_TYPE ='));

function fixture() {
    const timers = new Set();
    const calls = [];
    const host = {
        active: 'A',
        getChatMetadataJson() {
            return JSON.stringify({ conversationId: this.active, variables: { owner: this.active, counter: 1 } });
        },
        getChatJson: () => '[{"mes":"one"},{"mes":"two"}]',
        getMessageVariablesJson: () => '[[{}],[{"other":2}],[{"tail":3}]]',
        getSettingsJson: () => '{"variables":{"global":{"score":4}}}',
        getThirdPartySettingsJson: () => '{"variables":{"global":{"score":1,"deleted":true}},"theme":"dark"}',
        replaceChatVariables(data, id) { return this.active === id ? data : null; },
        replaceGlobalVariables: data => data,
        replaceMessageVariables(data, id) { return this.active === id; },
    };
    const call = (name, ...args) => {
        if (!name.startsWith('get')) calls.push([name, ...args]);
        return host[name]?.(...args);
    };
    const api = Function('window', 'callBridge', 'setTimeout', 'clearTimeout', 'safeWarn', 'normalizeStCharacter',
        `${runtime}\nreturn {state, refreshAll, flushAll, saveChat, saveMetadataDebounced, saveSettingsDebounced};`)(
        {}, call, cb => { timers.add(cb); return cb; }, cb => timers.delete(cb),
        (msg, error) => { throw error || Error(msg); }, obj => obj);
    api.refreshAll();
    return { ...api, host, calls, runTimers() { for (const cb of timers) cb(); timers.clear(); } };
}

test('metadata save commits to the original chat before refresh; timers and pagehide never replay snapshots', () => {
    const f = fixture();
    f.state.chatMetadata.variables.edited = true;
    f.saveMetadataDebounced();
    assert.deepEqual(f.calls, [['replaceChatVariables', '{"owner":"A","counter":1,"edited":true}', 'A', '{"owner":"A","counter":1}']]);
    f.host.active = 'B';
    f.refreshAll();
    f.runTimers();
    f.flushAll();
    assert.equal(f.state.chatId, 'B');
    assert.deepEqual(f.calls.map(c => c[0]), ['replaceChatVariables', 'saveThirdPartySettings']);
});

test('focus changes before JS refresh: both chat and message writes still carry A', () => {
    const f = fixture();
    f.host.active = 'B';
    f.state.chatMetadata.variables.x = 'A';
    f.state.chat[0].variables = [{ x: 'A' }];
    f.saveMetadataDebounced();
    f.saveChat();
    assert.deepEqual(f.calls.map(([method, , id]) => [method, id]), [['replaceChatVariables', 'A'], ['replaceMessageVariables', 'A']]);
    assert.deepEqual(JSON.parse(f.calls[1][1]), [[{ x: 'A' }], [{ other: 2 }], [{ tail: 3 }]]);
    f.refreshAll();
    f.runTimers();
    assert.equal(f.calls.length, 2);
});

test('a rejected swipe edit cannot be replayed against a shifted message on flush', () => {
    const f = fixture();
    f.state.chat[0].variables = [{ draft: 1 }];
    f.host.replaceMessageVariables = () => false;
    f.saveChat();
    f.host.getMessageVariablesJson = () => '[[{"other":2}]]';
    f.host.replaceMessageVariables = () => true;
    f.flushAll();
    assert.equal(f.calls.filter(([name]) => name === 'replaceMessageVariables').length, 1);
    f.refreshAll();
    assert.deepEqual(f.state.chat[0].variables, [{ other: 2 }]);
    f.state.chat[0].variables = [{ fresh: 3 }];
    f.saveChat();
    assert.equal(f.calls.filter(([name]) => name === 'replaceMessageVariables').length, 2);
});

test('host merge becomes the next baseline; stale settings cannot restore deleted globals', () => {
    const f = fixture();
    const vars = f.state.chatMetadata.variables;
    vars.local = true;
    f.host.replaceChatVariables = () => '{"counter":3,"local":true}';
    f.saveMetadataDebounced();
    assert.deepEqual(vars, { counter: 3, local: true });
    f.saveMetadataDebounced();
    const globals = f.state.thirdPartySettings.variables.global;
    assert.deepEqual(globals, { score: 4 });
    globals.extra = 1;
    f.saveSettingsDebounced();
    f.runTimers();
    assert.deepEqual(f.calls.map(c => c[0]), ['replaceChatVariables', 'replaceGlobalVariables', 'saveThirdPartySettings']);
    assert.equal(f.calls[1][2], '{"score":4}');
    assert.equal('variables' in JSON.parse(f.calls[2][1]), false);
});

test('async variable updater cannot commit after switching chats or observing newer variables', async () => {
    const f = fixture();
    globalThis.window = { SillyTavern: { getContext: () => f.state } };
    globalThis._ = { get: (obj, name) => obj[name] };
    try {
        const result = updateVariablesWith(async vars => ({ ...vars, stale: true }));
        f.host.active = 'B';
        f.refreshAll();
        await assert.rejects(result, /conversation changed/);
        assert.deepEqual(f.state.chatMetadata.variables, { owner: 'B', counter: 1 });
        const stale = updateVariablesWith(async vars => ({ ...vars, stale: true }));
        f.state.chatMetadata.variables.counter++;
        await assert.rejects(stale, /variables changed/);
        assert.deepEqual(f.state.chatMetadata.variables, { owner: 'B', counter: 2 });
    } finally {
        delete globalThis.window;
        delete globalThis._;
    }
});
