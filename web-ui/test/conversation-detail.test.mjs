import assert from "node:assert/strict";
import test from "node:test";
import { branchSelection, startConversationLoad } from "../app/lib/conversation-detail.ts";

function subscribe() {
  const pending = Promise.withResolvers();
  const updates = [];
  let getSignal;
  const load = startConversationLoad(
    (signal) => {
      getSignal = signal;
      // Even a response already queued when abort fires must be ignored.
      return pending.promise;
    },
    (detail) => updates.push(detail.title),
    (error) => updates.push(error.message),
  );
  return { pending, updates, getSignal, load };
}

for (const outcome of ["resolve", "reject"]) {
  test(`snapshot wins over late GET ${outcome} and keeps receiving updates`, async () => {
    const { pending, updates, getSignal, load } = subscribe();
    pending[outcome](outcome === "resolve" ? { title: "old" } : new Error("failed"));
    load.onSnapshot({ title: "live" });
    await Promise.resolve();
    assert.equal(getSignal.aborted, true);
    assert.equal(load.signal.aborted, false);
    load.onSnapshot({ title: "newer" });
    assert.deepEqual(updates, ["live", "newer"]);
  });
}

test("GET is available again after resubscription and closed subscriptions stay silent", async () => {
  const first = subscribe();
  first.load.onSnapshot({ title: "first" });
  first.load.close();
  const second = subscribe();
  second.load.close();
  const current = subscribe();
  first.load.onSnapshot({ title: "stale" });
  second.pending.resolve({ title: "stale" });
  current.pending.resolve({ title: "initial" });
  await Promise.resolve();
  current.load.onSnapshot({ title: "live" });
  assert.equal(second.getSignal.aborted, true);
  assert.equal(second.load.signal.aborted, true);
  assert.deepEqual(first.updates, ["first"]);
  assert.deepEqual(second.updates, []);
  assert.deepEqual(current.updates, ["initial", "live"]);
});

test("an early GET failure still allows recovery from the first snapshot", async () => {
  const { pending, updates, load } = subscribe();
  pending.reject(new Error("failed"));
  await Promise.resolve();
  load.onSnapshot({ title: "live" });
  assert.deepEqual(updates, ["failed", "live"]);
});

test("branch selection carries the clicked message ID even if another branch is removed", () => {
  const node = { messages: [{ id: "A" }, { id: "B" }, { id: "C" }], selectIndex: 0 };
  const request = branchSelection(node, 1);
  node.messages.shift();
  assert.deepEqual(request, { selectIndex: 1, expectedMessageId: "B" });
  assert.deepEqual(branchSelection(node, 1), { selectIndex: 1, expectedMessageId: "C" });
  assert.equal(branchSelection(node, 0), null);
  assert.equal(branchSelection(node, 2), null);
  assert.equal(branchSelection({ ...node, messages: [{}, {}] }, 1), null);
});
