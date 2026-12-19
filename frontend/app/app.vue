<script setup lang="ts">
import {
  defineAsyncComponent,
  nextTick,
  onMounted,
  onScopeDispose,
  ref,
  shallowRef,
  useTemplateRef,
  watch,
} from "vue";
import type GuestGatewayComponent from "./components/GuestGateway.vue";

const GuestGateway = defineAsyncComponent(
  () => import("./components/GuestGateway.vue"),
);
const launched = ref(false);
const chatVisible = ref(false);
const selected = ref(false);
const closing = ref(false);
const powerState = ref<"desktop" | "farewell" | "off">("desktop");
const confirmation = ref<"exit" | "shutdown">("exit");
const shortcut = useTemplateRef<HTMLButtonElement>("shortcut");
const startButton = useTemplateRef<HTMLButtonElement>("start-button");
const startMenu = useTemplateRef<HTMLElement>("start-menu");
const desktopSurface = useTemplateRef<HTMLElement>("desktop-surface");
const chatWindow = useTemplateRef<HTMLElement>("chat-window");
const gateway =
  useTemplateRef<InstanceType<typeof GuestGatewayComponent>>("guest-gateway");
const exitDialog = useTemplateRef<HTMLDialogElement>("exit-dialog");
const position = ref({ x: 0, y: 0 });
const shortcutPosition = ref({ x: 0, y: 0 });
const drag = shallowRef<{ pointerId: number; x: number; y: number }>();
const shortcutDrag = ref<{
  pointerId: number;
  startX: number;
  startY: number;
  x: number;
  y: number;
  moved: boolean;
}>();
const clockTime = shallowRef<Date>();
const clockFormat = new Intl.DateTimeFormat("en-US", {
  hour: "numeric",
  minute: "2-digit",
  hour12: true,
});
const minute = 60_000;
const shortcutStorageKey = "retrochat.desktop.shortcut-position";
const arrowOffsets = new Map([
  ["ArrowLeft", { x: -16, y: 0 }],
  ["ArrowRight", { x: 16, y: 0 }],
  ["ArrowUp", { x: 0, y: -16 }],
  ["ArrowDown", { x: 0, y: 16 }],
]);
let lastTap: number | undefined;
let mouseClicks = 0;
let ignoreShortcutClick = false;
let clockTimer: ReturnType<typeof setTimeout> | undefined;
let shutdownTimer: ReturnType<typeof setTimeout> | undefined;

function updateClock() {
  const now = new Date();
  clockTime.value = now;
  clockTimer = setTimeout(updateClock, minute - (now.getTime() % minute));
}

onMounted(() => {
  updateClock();
  restoreShortcutPosition();
});
onScopeDispose(() => {
  clearTimeout(clockTimer);
  clearTimeout(shutdownTimer);
});

function desktopPosition(element: HTMLElement, x: number, y: number) {
  const surface = desktopSurface.value;
  if (!surface) return { x, y };

  const inset = 6;
  const left = element.offsetLeft;
  const top = element.offsetTop;
  return {
    x: Math.max(
      inset - left,
      Math.min(x, surface.clientWidth - left - element.offsetWidth - inset),
    ),
    y: Math.max(
      inset - top,
      Math.min(y, surface.clientHeight - top - element.offsetHeight - inset),
    ),
  };
}

function moveWindow(x: number, y: number) {
  const popup = chatWindow.value;
  if (popup && chatVisible.value) position.value = desktopPosition(popup, x, y);
}

function moveShortcut(x: number, y: number) {
  if (shortcut.value)
    shortcutPosition.value = desktopPosition(shortcut.value, x, y);
}

function restoreShortcutPosition() {
  try {
    const stored = localStorage.getItem(shortcutStorageKey);
    if (stored === null) return;
    const offsets: unknown = JSON.parse(stored);
    if (!Array.isArray(offsets)) return;
    const [x, y] = offsets;
    if (
      typeof x === "number" &&
      typeof y === "number" &&
      Number.isFinite(x) &&
      Number.isFinite(y)
    )
      moveShortcut(x, y);
  } catch {
    // The shortcut remains usable when storage is unavailable or the saved position is invalid.
  }
}

function saveShortcutPosition() {
  const { x, y } = shortcutPosition.value;
  try {
    localStorage.setItem(shortcutStorageKey, JSON.stringify([x, y]));
  } catch {
    // The current position remains available for this visit.
  }
}

function startDrag(event: PointerEvent) {
  const titlebar = event.currentTarget;
  if (
    drag.value ||
    !event.isPrimary ||
    event.button !== 0 ||
    !(titlebar instanceof HTMLElement) ||
    (event.target instanceof Element && event.target.closest("button"))
  )
    return;
  event.preventDefault();
  titlebar.setPointerCapture(event.pointerId);
  drag.value = {
    pointerId: event.pointerId,
    x: event.clientX - position.value.x,
    y: event.clientY - position.value.y,
  };
}

function dragWindow(event: PointerEvent) {
  const active = drag.value;
  if (active?.pointerId === event.pointerId)
    moveWindow(event.clientX - active.x, event.clientY - active.y);
}

function stopDrag(event: PointerEvent) {
  if (drag.value?.pointerId === event.pointerId) drag.value = undefined;
}

function moveWithKeyboard(event: KeyboardEvent, target: "window" | "shortcut") {
  const step = arrowOffsets.get(event.key);
  if (!step || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey)
    return;
  event.preventDefault();
  if (target === "window") {
    moveWindow(position.value.x + step.x, position.value.y + step.y);
  } else {
    moveShortcut(
      shortcutPosition.value.x + step.x,
      shortcutPosition.value.y + step.y,
    );
    saveShortcutPosition();
  }
}

watch(
  [chatVisible, desktopSurface, chatWindow, shortcut],
  ([visible, surface, popup, icon], _, onCleanup) => {
    if (!import.meta.client || !surface || !icon) return;
    const observer = new ResizeObserver(() => {
      if (powerState.value !== "desktop") return;
      moveWindow(position.value.x, position.value.y);
      moveShortcut(shortcutPosition.value.x, shortcutPosition.value.y);
    });
    observer.observe(surface);
    observer.observe(icon);
    if (visible && popup) observer.observe(popup);
    onCleanup(() => observer.disconnect());
  },
  { flush: "post" },
);

function openChat() {
  launched.value = true;
  chatVisible.value = true;
  deselectShortcut();
  void nextTick(() => chatWindow.value?.focus());
}

function deselectShortcut() {
  selected.value = false;
  lastTap = undefined;
  mouseClicks = 0;
}

function clickShortcut(event: MouseEvent) {
  if (event.detail === 0) {
    openChat();
  } else if (!ignoreShortcutClick) {
    selected.value = true;
    mouseClicks++;
  }
}

function startShortcutDrag(event: PointerEvent) {
  if (
    shortcutDrag.value ||
    !event.isPrimary ||
    event.button !== 0 ||
    !shortcut.value
  )
    return;
  ignoreShortcutClick = false;
  if (event.pointerType === "touch") mouseClicks = 0;
  shortcut.value.setPointerCapture(event.pointerId);
  shortcutDrag.value = {
    pointerId: event.pointerId,
    startX: event.clientX,
    startY: event.clientY,
    x: shortcutPosition.value.x,
    y: shortcutPosition.value.y,
    moved: false,
  };
}

function dragShortcut(event: PointerEvent) {
  const active = shortcutDrag.value;
  if (active?.pointerId !== event.pointerId) return;
  const dx = event.clientX - active.startX;
  const dy = event.clientY - active.startY;
  if (!active.moved && Math.hypot(dx, dy) < 5) return;
  active.moved = true;
  selected.value = true;
  lastTap = undefined;
  mouseClicks = 0;
  moveShortcut(active.x + dx, active.y + dy);
}

function finishShortcutDrag(event: PointerEvent) {
  const active = shortcutDrag.value;
  if (active?.pointerId !== event.pointerId) return;
  shortcutDrag.value = undefined;
  if (active.moved) {
    ignoreShortcutClick = true;
    saveShortcutPosition();
  } else if (event.type === "pointerup" && event.pointerType === "touch") {
    if (lastTap !== undefined && event.timeStamp - lastTap <= 500) {
      openChat();
    } else {
      lastTap = event.timeStamp;
    }
  }
}

function doubleClickShortcut() {
  if (!ignoreShortcutClick && mouseClicks >= 2) openChat();
}

function minimizeChat() {
  drag.value = undefined;
  chatVisible.value = false;
  void nextTick(() => shortcut.value?.focus());
}

function toggleChat() {
  if (chatVisible.value) minimizeChat();
  else openChat();
}

function requestClose() {
  showConfirmation("exit");
}

function requestShutdown() {
  startMenu.value?.hidePopover();
  showConfirmation("shutdown");
}

function showConfirmation(kind: "exit" | "shutdown") {
  confirmation.value = kind;
  void nextTick(() => exitDialog.value?.showModal());
}

function cancelClose(event?: Event) {
  event?.preventDefault();
  if (closing.value) return;
  exitDialog.value?.close();
  if (confirmation.value === "shutdown") startButton.value?.focus();
}

function shutdown() {
  exitDialog.value?.close();
  clearTimeout(clockTimer);
  drag.value = undefined;
  chatVisible.value = false;
  powerState.value = "farewell";
  void gateway.value?.logout();
  shutdownTimer = setTimeout(() => {
    powerState.value = "off";
  }, 1800);
}

async function confirmClose() {
  if (closing.value) return;
  if (confirmation.value === "shutdown") {
    shutdown();
    return;
  }
  closing.value = true;
  try {
    const signedOut = (await gateway.value?.logout()) ?? true;
    exitDialog.value?.close();
    if (signedOut) {
      launched.value = false;
      position.value = { x: 0, y: 0 };
      minimizeChat();
    }
  } finally {
    closing.value = false;
  }
}
</script>

<template>
  <div
    v-if="powerState !== 'off'"
    v-show="powerState === 'desktop'"
    class="desktop"
  >
    <main
      ref="desktop-surface"
      class="desktop-surface"
      @click.self="deselectShortcut"
    >
      <button
        ref="shortcut"
        class="desktop-shortcut"
        :class="{ 'is-selected': selected, 'is-dragging': shortcutDrag?.moved }"
        :style="{
          translate: `${shortcutPosition.x}px ${shortcutPosition.y}px`,
        }"
        type="button"
        aria-label="Open RetroChat"
        aria-haspopup="dialog"
        :aria-controls="launched ? 'chat-window' : undefined"
        :aria-describedby="launched ? undefined : 'shortcut-help'"
        @click="clickShortcut"
        @dblclick="doubleClickShortcut"
        @keydown="moveWithKeyboard($event, 'shortcut')"
        @pointerdown="startShortcutDrag"
        @pointermove="dragShortcut"
        @pointerup="finishShortcutDrag"
        @pointercancel="finishShortcutDrag"
        @lostpointercapture="finishShortcutDrag"
      >
        <span class="shortcut-icon" aria-hidden="true">
          <span class="pixel-chat" />
          <span class="shortcut-arrow">↗</span>
        </span>
        <span class="shortcut-label">RetroChat</span>
      </button>
      <div v-if="launched" v-show="chatVisible" class="desktop-window">
        <section
          id="chat-window"
          ref="chat-window"
          class="retro-window chat-popup"
          :style="{ translate: `${position.x}px ${position.y}px` }"
          role="dialog"
          aria-labelledby="chat-window-title"
          tabindex="-1"
        >
          <header
            class="titlebar draggable-titlebar"
            :class="{ 'is-dragging': drag }"
            tabindex="0"
            aria-label="Move RetroChat with the arrow keys"
            @keydown.self="moveWithKeyboard($event, 'window')"
            @pointerdown="startDrag"
            @pointermove="dragWindow"
            @pointerup="stopDrag"
            @pointercancel="stopDrag"
            @lostpointercapture="stopDrag"
          >
            <span class="pixel-chat" aria-hidden="true" />
            <h1 id="chat-window-title">RetroChat</h1>
            <div class="window-controls">
              <button
                class="retro-button"
                type="button"
                aria-label="Minimize RetroChat"
                @click="minimizeChat"
              >
                <span aria-hidden="true">▁</span>
              </button>
              <button
                class="retro-button"
                type="button"
                aria-label="Close RetroChat"
                aria-haspopup="dialog"
                :disabled="gateway?.canClose === false"
                @click="requestClose"
              >
                <span aria-hidden="true">×</span>
              </button>
            </div>
          </header>
          <Suspense>
            <GuestGateway ref="guest-gateway" />
            <template #fallback>
              <p class="boot-screen" role="status">Opening RetroChat…</p>
            </template>
          </Suspense>
        </section>
      </div>
    </main>
    <footer class="taskbar">
      <button
        ref="start-button"
        class="retro-button taskbar-start"
        type="button"
        popovertarget="start-menu"
      >
        <span class="start-symbol" aria-hidden="true" />
        Start
      </button>
      <nav
        id="start-menu"
        ref="start-menu"
        class="retro-window start-menu"
        popover
        aria-label="Start menu"
      >
        <button
          class="menu-button start-action"
          type="button"
          aria-haspopup="dialog"
          @click="requestShutdown"
        >
          <span aria-hidden="true">⏻</span>
          Shut Down
        </button>
      </nav>
      <button
        v-if="launched"
        class="retro-button taskbar-app"
        type="button"
        aria-controls="chat-window"
        :aria-pressed="chatVisible"
        @click="toggleChat"
      >
        <span class="pixel-chat" aria-hidden="true" />
        RetroChat
      </button>
      <p v-else id="shortcut-help" class="taskbar-help">
        <span class="mouse-hint">Double-click to open</span>
        <span class="touch-hint">Double-tap to open</span>
      </p>
      <time class="taskbar-clock" :datetime="clockTime?.toISOString()">
        {{ clockTime ? clockFormat.format(clockTime) : "--:--" }}
      </time>
    </footer>
    <dialog
      ref="exit-dialog"
      class="retro-window exit-dialog"
      role="alertdialog"
      aria-labelledby="exit-question"
      @cancel="cancelClose"
    >
      <header class="titlebar">RetroChat</header>
      <div class="exit-dialog-content">
        <p id="exit-question">
          {{
            confirmation === "shutdown"
              ? "Are you sure you want to shut down?"
              : "Are you sure you want to exit?"
          }}
        </p>
        <div class="exit-actions">
          <button
            class="retro-button"
            type="button"
            autofocus
            :disabled="closing"
            @click="cancelClose()"
          >
            Cancel
          </button>
          <button
            class="retro-button"
            type="button"
            :disabled="closing"
            @click="confirmClose"
          >
            {{
              confirmation === "shutdown"
                ? "Yes"
                : closing
                  ? "Exiting…"
                  : "Exit"
            }}
          </button>
        </div>
      </div>
    </dialog>
  </div>
  <div v-if="powerState !== 'desktop'" class="power-screen">
    <p v-if="powerState === 'farewell'" class="farewell-message" role="status">
      Goodbye!
    </p>
    <span v-else class="sr-only">RetroChat is shut down.</span>
  </div>
</template>

<style lang="scss" src="./assets/retro.scss"></style>
