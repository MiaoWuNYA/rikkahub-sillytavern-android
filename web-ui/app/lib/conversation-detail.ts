import type { ConversationDto, MessageNodeDto, SelectMessageNodeRequest } from "~/types";

// GET is only a fallback until this subscription receives its first live snapshot.
export function startConversationLoad(
  get: (signal: AbortSignal) => Promise<ConversationDto>,
  apply: (detail: ConversationDto) => void,
  fail: (error: Error) => void,
) {
  const initial = new AbortController();
  const stream = new AbortController();
  void get(initial.signal).then(
    (detail) => {
      if (!initial.signal.aborted) apply(detail);
    },
    (error) => {
      if (!initial.signal.aborted) fail(error);
    },
  );

  return {
    signal: stream.signal,
    onSnapshot(detail: ConversationDto) {
      if (stream.signal.aborted) return;
      initial.abort();
      apply(detail);
    },
    close() {
      stream.abort();
      initial.abort();
    },
  };
}

export function branchSelection(
  node: MessageNodeDto,
  selectIndex: number,
): SelectMessageNodeRequest | null {
  const expectedMessageId = node.messages[selectIndex]?.id;
  if (!expectedMessageId || selectIndex === node.selectIndex) return null;
  return { selectIndex, expectedMessageId };
}
