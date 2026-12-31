import { preview } from "vite";
import assert from "node:assert/strict";

// The test uses a separate browser context, QA database and isolated build output.
export async function browserCheck(accounts) {
  const { chromium } = await import(process.env.GOVCARE_PLAYWRIGHT_MODULE || "playwright");
  const server = await preview({
    build: { outDir: process.env.AUDIT_UI },
    preview: { host: "127.0.0.1", port: 5300, strictPort: true },
  });
  const browser = await chromium.launch({
    headless: true,
    executablePath: process.env.GOVCARE_CHROMIUM_EXECUTABLE || undefined,
  });
  try {
    for (const role of ["hospital_admin", "nurse"]) {
      const context = await browser.newContext({ viewport: { width: 1440, height: 950 } });
      await context.addInitScript(({ token, user }) => {
        localStorage.setItem("govcare-api-token", token);
        localStorage.setItem(
          "govcare-local-auth-user",
          JSON.stringify({ uid: user.uid, email: user.email, intendedRole: user.role }),
        );
      }, accounts[role]);
      await context.route("**/api/**", async (route) => {
        const url = new URL(route.request().url());
        url.host = "127.0.0.1:61484";
        const response = await route.fetch({ url: url.href }).catch(() => {throw Error("QA API unavailable for "+url.pathname)});
        await route.fulfill({ response });
      });
      const page = await context.newPage();
      const errors = [];
      page.on("pageerror", (e) => errors.push(e.message));
      page.setDefaultTimeout(20000);
      try {
        await page.goto("http://127.0.0.1:5300/" + (role === "hospital_admin" ? "audit-logs" : ""));
        const click = (name) => page.getByRole("button", { name, exact: true }).first().click();
        if (role === "hospital_admin") {
          await page.getByText("Activities today", { exact: true }).first().waitFor();
          await page
            .getByRole("button", { name: /^Failed operations/ })
            .first()
            .click();
          await page.locator("tbody tr").first().click();
          await page.getByRole("dialog").waitFor();
          await click("Close");
          await click("Task monitor");
          await click("Completed");
          await page.locator("tbody tr").first().waitFor();
          await click("Reports");
          await click("Security incidents");
          await page.locator("tbody tr").first().waitFor();
          await page.setViewportSize({ width: 390, height: 840 });
          assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1));
        } else {
          await page.getByRole("button", { name: "My tasks", exact: true }).first().press("Enter");
          await page.getByText("All authorized tasks", { exact: true }).waitFor();
          await page.getByRole("heading",{name:/My tasks/}).waitFor();
          assert.equal(await page.locator('a[href="/audit-logs"]').count(), 0);
        }
        assert.deepEqual(errors, []);
        console.log(role + " browser passed");
      } catch (e) {
        console.log(errors, (await page.locator("body").innerText()).slice(0, 1200));
        throw e;
      } finally {
        await context.unrouteAll({behavior:"wait"});
        await context.close();
      }
    }
  } finally {
    await browser.close();
    await server.close();
  }
}
