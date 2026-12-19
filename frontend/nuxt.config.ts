export default defineNuxtConfig({
  modules: ["@nuxt/eslint", "@pinia/nuxt"],
  devtools: { enabled: false },
  typescript: { strict: true },
  app: {
    head: {
      title: "RetroChat",
      htmlAttrs: { lang: "en" },
    },
  },
  nitro: {
    prerender: { routes: ["/"] },
  },
});
