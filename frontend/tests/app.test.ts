import { createSSRApp } from "vue";
import { renderToString } from "vue/server-renderer";
import { expect, test } from "vitest";
import App from "../app/app.vue";

test("renders the RetroChat shell on the server", async () => {
  const html = await renderToString(createSSRApp(App));
  expect(html).toContain("<main>");
  expect(html).toContain("<h1>RetroChat</h1>");
  expect(html).toContain("Internet before algorithms. Just people talking.");
});
