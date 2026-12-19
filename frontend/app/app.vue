<script setup lang="ts">
import { defineAsyncComponent, nextTick, ref, useTemplateRef } from "vue";

const GuestGateway = defineAsyncComponent(
  () => import("./components/GuestGateway.vue"),
);
const launched = ref(false);
const chatVisible = ref(false);
const selected = ref(false);
const shortcut = useTemplateRef<HTMLButtonElement>("shortcut");
const chatWindow = useTemplateRef<HTMLElement>("chat-window");
let lastTap: number | undefined;

function openChat() {
  launched.value = true;
  chatVisible.value = true;
  deselectShortcut();
  void nextTick(() => chatWindow.value?.focus());
}

function deselectShortcut() {
  selected.value = false;
  lastTap = undefined;
}

function clickShortcut(event: MouseEvent) {
  if (event.detail === 0) {
    openChat();
  } else {
    selected.value = true;
  }
}

function tapShortcut(event: PointerEvent) {
  if (event.pointerType !== "touch" || !event.isPrimary) return;
  if (lastTap !== undefined && event.timeStamp - lastTap <= 500) {
    openChat();
  } else {
    lastTap = event.timeStamp;
  }
}

function toggleChat() {
  if (chatVisible.value) {
    chatVisible.value = false;
    void nextTick(() => shortcut.value?.focus());
  } else {
    openChat();
  }
}
</script>

<template>
  <div class="desktop">
    <main class="desktop-surface" @click.self="deselectShortcut">
      <button
        v-show="!chatVisible"
        ref="shortcut"
        class="desktop-shortcut"
        :class="{ 'is-selected': selected }"
        type="button"
        aria-label="Open RetroChat"
        :aria-describedby="launched ? undefined : 'shortcut-help'"
        @click="clickShortcut"
        @dblclick="openChat"
        @pointerup="tapShortcut"
      >
        <span class="shortcut-icon" aria-hidden="true">
          <span class="pixel-chat" />
          <span class="shortcut-arrow">↗</span>
        </span>
        <span class="shortcut-label">RetroChat</span>
      </button>
      <div
        v-if="launched"
        v-show="chatVisible"
        id="chat-window"
        ref="chat-window"
        class="desktop-window"
        role="region"
        aria-label="RetroChat"
        tabindex="-1"
      >
        <Suspense>
          <GuestGateway />
          <template #fallback>
            <section class="retro-window login-window">
              <header class="titlebar">
                <span class="pixel-chat" aria-hidden="true" />
                <h1>RetroChat</h1>
              </header>
              <p class="boot-screen" role="status">Opening RetroChat…</p>
            </section>
          </template>
        </Suspense>
      </div>
    </main>
    <footer class="taskbar">
      <span class="taskbar-desktop">Desktop</span>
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
    </footer>
  </div>
</template>

<style lang="scss" src="./assets/retro.scss"></style>
