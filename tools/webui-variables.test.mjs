import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = readFileSync(new URL('../app/src/main/assets/webui/app.js', import.meta.url), 'utf8')
  .replace('function buildCardBridge(', 'window.buildCardBridge = function buildCardBridge(');

function page() {
  const writes = [];
  const requests = [];
  const scopes = new Map();
  const storageCalls = [];
  const element = { addEventListener() {} };
  const window = {
    document: { getElementById: () => element, addEventListener() {} },
    addEventListener() {}, requestAnimationFrame: () => 1, RikkaCompat: {},
    localStorage: {
      getItem(key) { storageCalls.push(key); return '{"old":1}'; },
      setItem(key) { storageCalls.push(key); },
    },
    rikkaNative: {
      syncCall(method, payload) {
        if (method === 'getVariables') return JSON.stringify(scopes.get(payload) ?? {});
        if (method !== 'setVariables') return 'null';
        const { scope, vars } = JSON.parse(payload);
        requests.push(JSON.parse(payload));
        writes.push(scope);
        scopes.set(scope, vars);
        return 'true';
      },
    },
  };
  window.window = window;
  vm.runInNewContext(source, window);
  function card(id) {
    const frame = { parent: window, localStorage: window.localStorage };
    frame.window = frame;
    vm.runInNewContext(window.buildCardBridge(id, 0, 'char', 'user'), frame);
    return frame.TavernHelper;
  }
  const messages = (...ids) => window.webui.setState({ messages: ids.map(id => ({ id })) });
  return { api: window.TavernHelper, webui: window.webui, messages, card, writes, storageCalls, scopes, requests };
}

test('async in-place edits send the original base and return a detached copy', async () => {
  const { api, scopes, requests } = page();
  scopes.set('local', { hp: { value: 1 } });
  const result = await api.updateVariablesWith(async vars => {
    vars.hp.value++;
    return vars;
  }, 'chat');
  assert.deepEqual(requests[0].base, { hp: { value: 1 } });
  assert.deepEqual(requests[0].vars, { hp: { value: 2 } });
  result.hp.value++;
  assert.equal(api.getVariable('hp.value'), 2);
});

test('initialization ignores legacy storage and replaces both domains without echoing', () => {
  const { api, webui, writes, storageCalls } = page();
  assert.equal(api.getVariables().old, undefined);
  webui.setVariables('{"local":{"hp":1},"global":{"shared":2}}');
  assert.equal(api.getVariables('chat').hp, 1);
  assert.equal(api.getVariables('global').shared, 2);
  webui.setVariables({ global: { shared: 3 } });
  assert.equal(api.getVariables().hp, undefined);
  assert.equal(api.getVariables('global').shared, 3);
  webui.setVariables('{}');
  assert.equal(api.getVariables('global').shared, undefined);
  assert.deepEqual(writes, []);
  api.replaceVariables({ hp: 5 }, 'chat');
  assert.equal(api.getVariables('local').hp, 5);
  assert.deepEqual(writes, ['local']);
  assert.deepEqual(storageCalls, []);
});

test('iframe defaults to its own message, explicit floors resolve to visible UUIDs', () => {
  const { api, card, messages, writes } = page();
  messages('first', 'last');
  const first = card('first');
  const last = card('last');
  first.replaceVariables({ value: 1 }, 'message');
  last.insertOrAssignVariables({ value: 2 }, { type: 'message' });
  assert.equal(first.getVariables('message').value, 1);
  assert.equal(first.getVariables({ type: 'message', message_id: -1 }).value, 2);
  assert.equal(last.getVariables({ type: 'message', message_id: 0 }).value, 1);
  assert.equal(api.getVariables({ type: 'message', message_id: 'latest' }).value, 2);
  messages('another-swipe', 'last');
  assert.equal(api.getVariables({ type: 'message', message_id: 0 }).value, undefined);
  first.replaceVariables({ value: 9 }, 'message');
  api.replaceVariables({}, { type: 'message', message_id: 42 });
  assert.deepEqual(writes, ['message:first', 'message:last']);
});

test('an asynchronous update keeps the original message when visible indices shift', async () => {
  const { api, messages, writes } = page();
  messages('m1');
  const result = api.updateVariablesWith(async () => ({ n: 3 }), { type: 'message', message_id: 0 });
  messages('m0', 'm1');
  await result;
  assert.deepEqual(writes, ['message:m1']);
});

test('invalid writes do not clear chat and scope IDs remain case-sensitive', () => {
  const { api, writes } = page();
  api.replaceVariables(null, 'chat');
  api.replaceVariables([], 'global');
  api.replaceVariables({}, 'unknown');
  api.replaceVariables({}, { type: false });
  api.replaceVariables({}, { message_id: 1 });
  api.replaceVariables({ value: 3 }, { type: 'script', script_id: 'Foo' });
  assert.equal(api.getVariables({ type: 'script', script_id: 'foo' }).value, undefined);
  assert.equal(api.getVariables('script:Foo').value, 3);
  assert.deepEqual(writes, ['script:Foo']);
});

test('partial edits preserve native changes pending delivery to the page', () => {
  const { webui, card, messages, scopes } = page();
  messages('first');
  webui.setVariables({ local: { old: 1 } });
  scopes.set('local', { native: 2 });
  const first = card('first');
  assert.equal(first.setVariable('hp', 5), true);
  assert.deepEqual(scopes.get('local'), { native: 2, hp: 5 });
  assert.equal(first.getVariable('native'), 2);
  first.setVariable('hp', 10, { type: 'message' });
  assert.deepEqual(scopes.get('message:first'), { hp: 10 });
});
