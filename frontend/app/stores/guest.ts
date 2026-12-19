import { chatApi, isUnauthorized, type Guest } from "~/services/chat-api";

export const useGuestStore = defineStore("guest", () => {
  const guest = shallowRef<Guest | null>(null);

  async function restore(signal?: AbortSignal) {
    try {
      guest.value = await chatApi.current(signal);
    } catch (error) {
      if (!isUnauthorized(error)) throw error;
      guest.value = null;
    }
  }

  async function login(nickname: string, signal?: AbortSignal) {
    guest.value = await chatApi.login(nickname, signal);
  }

  async function logout(signal?: AbortSignal) {
    try {
      await chatApi.logout(signal);
    } catch (error) {
      if (!isUnauthorized(error)) throw error;
    }
    guest.value = null;
  }

  function expire() {
    guest.value = null;
  }

  return { guest, restore, login, logout, expire };
});
