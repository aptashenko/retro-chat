import { createSSRApp } from "vue";
import { renderToString } from "vue/server-renderer";
import { expect, test } from "vitest";
import App from "../app/app.vue";

test("renders the desktop shortcut and keeps the chat closed on the server", async () => {
  const html = await renderToString(createSSRApp(App));
  expect(html).toContain('aria-label="Open RetroChat"');
  expect(html).toContain("Double-click to open");
  expect(html).toContain('popovertarget="start-menu"');
  expect(html).toContain("Shut Down");
  expect(html).toContain('<time class="taskbar-clock">--:--</time>');
  expect(html).not.toContain('id="chat-window"');
});
