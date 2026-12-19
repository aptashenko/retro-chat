import { chatApi, errorMessage, type MafiaView } from "~/services/chat-api";
import { ChatCommandError } from "~/services/chat-connection";
import type { ComputedRef } from "vue";

export function useMafia(
  room: ComputedRef<string | undefined>,
  send: (room: string, text: string, turn: string | null) => Promise<void>,
) {
  const view = shallowRef<MafiaView>();
  const problem = ref("");
  const status = ref("");
  const busy = ref(false);
  const expanded = ref(false);
  const showInfo = ref(false);
  let snapshot: AbortController | undefined;

  async function refresh() {
    snapshot?.abort();
    const name = room.value;
    if (!name) return;
    const controller = new AbortController();
    snapshot = controller;
    try {
      const current = await chatApi.mafia(name, controller.signal);
      if (controller.signal.aborted) return;
      if (view.value?.turn !== current.turn) status.value = "";
      view.value = current;
    } catch (error) {
      if (!controller.signal.aborted)
        problem.value = errorMessage(
          error,
          "Could not load Mafia. Try refreshing.",
        );
    }
  }

  async function run(text: string) {
    const name = room.value;
    problem.value = "";
    status.value = "";
    if (!name) {
      problem.value = "Mafia commands are available only in #mafia.";
      return false;
    }
    expanded.value = true;
    if (/^\/mafia\s+(?:info|help|инфо)$/iu.test(text)) {
      showInfo.value = true;
      return true;
    }
    if (/^\/mafia$/i.test(text)) return true;
    if (busy.value) return false;

    const turn = view.value?.turn ?? null;
    const voting = /^\/mafia\s+vote\s+\S/i.test(text);
    if (voting && !turn) {
      problem.value = view.value
        ? "There is no active Mafia vote in this channel."
        : "The Mafia game state is unavailable. Refresh the channel and try again.";
      return false;
    }
    busy.value = true;
    try {
      await send(name, text, turn);
      if (room.value === name && voting && view.value?.turn === turn)
        status.value = "Vote received.";
      return true;
    } catch (error) {
      if (room.value === name)
        problem.value =
          error instanceof ChatCommandError
            ? error.message
            : "An unexpected error occurred while sending the Mafia command.";
      return false;
    } finally {
      busy.value = false;
    }
  }

  watch(room, () => {
    view.value = undefined;
    expanded.value = false;
    showInfo.value = false;
    problem.value = "";
    status.value = "";
    void refresh();
  });
  onScopeDispose(() => snapshot?.abort());

  return { view, problem, status, busy, expanded, showInfo, refresh, run };
}
