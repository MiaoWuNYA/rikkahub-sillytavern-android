// node --experimental-default-type=module --test tools/mvu-31.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { event_types } from '../app/src/main/assets/st-runtime/vendor/st/events.js';
import { tavern_events } from '../app/src/main/assets/st-runtime/shims/constants.js';
import { getLorebookEntries, getWorldbook } from '../app/src/main/assets/st-runtime/shims/lorebook-shims.js';
import { getChatMessages, setChatMessages, setChatMessage } from '../app/src/main/assets/st-runtime/shims/chat-shims.js';

// Execute the actual runtime functions without booting the Android WebView and extension loader.
const source = readFileSync(new URL('../app/src/main/assets/st-runtime/runtime.js', import.meta.url), 'utf8');
function bind(name, deps) {
    const start = source.indexOf(`function ${name}(`);
    assert.ok(start >= 0);
    const end = source.indexOf('\n}', start);
    return Function(...Object.keys(deps), `return ${source.slice(start, end + 2)}`)(...Object.values(deps));
}

function fixture() {
    const state = { chatId: 'conv-31', chat: [] };
    const text = [{ mes: 'B', swipes: ['A', 'B'], swipe_id: 1 }, { mes: 'C' }];
    let stored = '[[{"a":1},{"b":2}],[{"other":3}],[{"tail":4}]]';
    const bridge = {
        getActiveConversationId: () => 'conv-31',
        getChatJson: () => JSON.stringify(text),
        getMessageVariablesJson(...args) { assert.equal(args.length, 0); return stored; },
        replaceMessageVariables(json) { assert.equal(this, bridge); stored = json; return true; },
    };
    const st = { getCurrentChatId: () => state.chatId, getContext: () => state };
    globalThis.window = { SillyTavern: st, RikkaBridge: bridge };
    const pull = bind('pullChat', { state, lastPullChatAt: 0, rebuildChatFingerprint() {},
        callBridge: (name, ...args) => bridge[name](...args) });
    pull(true);
    return { state, bridge, st, reload: () => pull(true), saved: () => JSON.parse(stored) };
}

test('CHAT_CHANGED matches getCurrentChatId; legacy event retains messages', () => {
    const { state, st } = fixture();
    const events = [];
    const notify = bind('notifyChatReady', { state, SillyTavern: st, event_types,
        eventSource: { emit: (...args) => events.push(args) } });
    for (const id of ['conv-31', 'conv-32', '']) {
        state.chatId = id;
        notify();
        assert.deepEqual(events.splice(0), [['chat_changed', { chatId: id, messages: state.chat }],
            [tavern_events.CHAT_CHANGED, st.getCurrentChatId()]]);
    }
});

test('MVU sees [initvar] comment before filtering; Worldbook projection stays unchanged', async () => {
    const { state } = fixture();
    state.loadWorldInfo = async () => ({ entries: { 7: { comment: '[initvar] HP', content: 'hp: 10' },
        8: { comment: '', name: 'ignored' }, 9: { name: 'fallback' } } });
    const entries = await getLorebookEntries('card');
    assert.deepEqual(entries.map(e => e.comment), ['[initvar] HP', '', 'fallback']);
    assert.equal(entries[0].name, entries[0].comment);
    assert.equal((await getLorebookEntries('card', { filter: { comment: '[initvar] HP' } })).length, 1);
    assert.equal('comment' in (await getWorldbook('card'))[0], false);
});

test('MVU round trip: all swipes survive a fresh host pull; preserve other and unseen rows', async () => {
    const { state, saved, reload } = fixture();
    const [msg] = getChatMessages(0, { include_swipes: true });
    assert.deepEqual(msg.swipes_data, [{ a: 1 }, { b: 2 }]);
    msg.swipes_data[0].stat_data = { hp: 10 };
    assert.equal(state.chat[0].variables[0].stat_data, undefined);
    state.chat[1].variables = [{ stale: true }];
    await setChatMessages([{ message_id: 0, swipes_data: msg.swipes_data }], { refresh: 'none' });
    assert.deepEqual(saved(), [msg.swipes_data, [{ other: 3 }], [{ tail: 4 }]]);
    msg.swipes_data[0].stat_data.hp = 0;
    assert.equal(state.chat[0].variables[0].stat_data.hp, 10);
    reload();
    assert.deepEqual(getChatMessages(0)[0].data, { b: 2 });
    assert.equal(getChatMessages(0, { include_swipes: true })[0].swipes_data[0].stat_data.hp, 10);
    await setChatMessage({ swipes_data: [{ single: true }] }, -1);
    reload();
    assert.deepEqual(getChatMessages(1)[0].data, { single: true });
});

test('unsupported writes reject before local edits; ordinary text edits still work', async () => {
    for (const failure of [b => delete b.replaceMessageVariables, b => b.replaceMessageVariables = () => false,
        b => b.replaceMessageVariables = () => true, b => b.getActiveConversationId = () => 'other',
        b => b.getMessageVariablesJson = () => '{}', b => b.getMessageVariablesJson = () => 'invalid',
        b => b.replaceMessageVariables = () => { throw Error('offline'); }]) {
        const { bridge, state } = fixture();
        failure(bridge);
        const before = structuredClone(state.chat);
        await assert.rejects(setChatMessages([{ message_id: 0, message: 'edit', swipes_data: [{}, {}] }]));
        assert.deepEqual(state.chat, before);
        await setChatMessage('ok', 1);
        assert.equal(state.chat[1].mes, 'ok');
    }
});

test('invalid batch never writes the first row or silently discards swipes', async () => {
    const { saved } = fixture();
    const before = saved();
    for (const bad of [[], [{}], [null, {}], [new Map(), {}], [1, 2], {}, null]) {
        await assert.rejects(setChatMessages([{ message_id: 1, swipes_data: [{}] },
            { message_id: 0, swipes_data: bad }]), /swipes_data/);
        assert.deepEqual(saved(), before);
    }
});

test('first write with no stored variables fills missing rows and uses one batch', async () => {
    const { bridge, saved, reload } = fixture();
    bridge.replaceMessageVariables('[]');
    const write = bridge.replaceMessageVariables.bind(bridge);
    let writes = 0;
    bridge.replaceMessageVariables = json => { writes++; return write(json); };
    await setChatMessages([{ message_id: 1, swipes_data: [{ x: 1 }] }]);
    assert.deepEqual(saved(), [[{}], [{ x: 1 }]]);
    await setChatMessages([{ message_id: 1, swipes_data: [{ x: 2 }] },
        { message_id: 0, swipes_data: [{ a: 1 }, { b: 2 }] }]);
    assert.equal(writes, 2);
    reload();
    assert.deepEqual(getChatMessages('all').map(m => m.data), [{ b: 2 }, { x: 2 }]);
});

test('conversation switch during host read prevents the write', async () => {
    const { bridge, saved } = fixture();
    const before = saved();
    bridge.getMessageVariablesJson = () => {
        bridge.getActiveConversationId = () => 'new';
        return JSON.stringify(before);
    };
    await assert.rejects(setChatMessage({ swipes_data: [{}] }, 1), /conversation changed/);
    assert.deepEqual(saved(), before);
});

test('simultaneous swipes and swipes_data resize is accepted', async () => {
    const { saved } = fixture();
    await setChatMessages([{
        message_id: 1,
        swipes: ['C1', 'C2'],
        swipes_data: [{ v: 1 }, { v: 2 }],
    }], { refresh: 'none' });
    assert.deepEqual(saved()[1], [{ v: 1 }, { v: 2 }]);
});
