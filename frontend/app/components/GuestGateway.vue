<script setup lang="ts">
import { ChatApiError, errorMessage } from "~/services/chat-api";
import { useGuestStore } from "~/stores/guest";

const session = useGuestStore();
const nickname = ref("");
const checking = ref(true);
const unavailable = ref(false);
const busy = ref(false);
const canClose = computed(() => !checking.value && !busy.value);
const problem = ref("");
const lifetime = new AbortController();

async function restore() {
  checking.value = true;
  unavailable.value = false;
  problem.value = "";
  try {
    await session.restore(lifetime.signal);
  } catch {
    unavailable.value = true;
    problem.value = "Could not reach RetroChat.";
  } finally {
    checking.value = false;
  }
}

async function login() {
  if (busy.value) return;
  busy.value = true;
  problem.value = "";
  try {
    await session.login(nickname.value.trim(), lifetime.signal);
    nickname.value = "";
  } catch (error) {
    if (
      error instanceof ChatApiError &&
      error.code === "SESSION_ALREADY_ACTIVE"
    ) {
      await restore();
    } else {
      problem.value = errorMessage(error, "Could not sign in. Try again.");
    }
  } finally {
    busy.value = false;
  }
}

async function logout() {
  if (!canClose.value) return false;
  if (!session.guest) return true;
  busy.value = true;
  problem.value = "";
  try {
    await session.logout(lifetime.signal);
    return true;
  } catch (error) {
    problem.value = errorMessage(error, "Could not sign out. Try again.");
    return false;
  } finally {
    busy.value = false;
  }
}

defineExpose({ canClose, logout });

function expire() {
  session.expire();
  problem.value = "Your guest session ended. Choose a nickname to reconnect.";
}

onMounted(() => void restore());
onScopeDispose(() => lifetime.abort());
</script>

<template>
  <ChatWorkspace
    v-if="session.guest"
    :key="session.guest.userId"
    :guest="session.guest"
    :signing-out="busy"
    :session-problem="problem"
    @logout="logout"
    @expired="expire"
  />
  <div v-else class="login-window">
    <div class="login-layout">
      <div class="login-art" aria-hidden="true">
        <div class="monitor">
          <div class="monitor-screen">
            <span class="screen-line" />
            <span class="screen-line screen-line-short" />
            <span class="screen-cursor" />
          </div>
          <span class="monitor-light" />
        </div>
        <span class="monitor-foot" />
      </div>
      <div class="login-content">
        <p class="tagline">
          Internet before algorithms.<br />Just people talking.
        </p>
        <p v-if="checking" role="status">Checking your session…</p>
        <div v-else-if="unavailable">
          <p class="notice notice-error" role="alert">{{ problem }}</p>
          <button class="retro-button" type="button" @click="restore">
            Try again
          </button>
        </div>
        <form v-else class="login-form" @submit.prevent="login">
          <label for="nickname">Nickname</label>
          <input
            id="nickname"
            v-model="nickname"
            class="retro-input"
            autocomplete="nickname"
            autocapitalize="off"
            :spellcheck="false"
            maxlength="20"
            required
            aria-describedby="nickname-hint"
          />
          <small id="nickname-hint"
            >3–20 letters, digits, underscores or hyphens.</small
          >
          <p v-if="problem" class="notice notice-error" role="alert">
            {{ problem }}
          </p>
          <button
            class="retro-button primary-button"
            type="submit"
            :disabled="busy"
          >
            {{ busy ? "Connecting…" : "Connect" }}
          </button>
        </form>
      </div>
    </div>
    <footer class="statusbar">
      <span class="status-cell"
        ><span class="status-light" aria-hidden="true" /> Guest access</span
      >
    </footer>
  </div>
</template>
