const { chromium } = require("playwright");
const assert = require("node:assert/strict");
const path = require("node:path");

async function openClinics(browser, role, lang) {
  const login = await fetch("http://127.0.0.1:56785/api/auth/local-login", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      email: role + "@clinic.test",
      password: process.env.CLINIC_TEST_PASSWORD,
    }),
  });
  assert.ok(login.ok, role + " login failed");
  const page = await browser.newPage({
    viewport: { width: 1440, height: 960 },
  });
  page.setDefaultTimeout(10000);
  await page.addInitScript(
    ({ lang, d }) => {
      localStorage.setItem("govcare-theme", "dark");
      localStorage.setItem("govcare-language", lang);
      localStorage.setItem(
        "govcare-local-auth-user",
        JSON.stringify({ ...d.user, intendedRole: d.user.role }),
      );
      localStorage.setItem("govcare-api-token", d.token);
      localStorage.setItem(
        "govcare-auth-session",
        JSON.stringify({
          profile: d.user,
          sessionExpiresAt: Date.now() + 1200000,
        }),
      );
    },
    { lang, d: await login.json() },
  );
  await page.goto("http://127.0.0.1:56786/clinics");
  await page.locator(".cl-metrics").waitFor();
  return page;
}
module.exports = { openClinics };
if (require.main === module) (async () => {
  const browser = await chromium.launch({
    executablePath: "C:/Program Files/Google/Chrome/Application/chrome.exe",
    headless: true,
  });
  try {
    for (const lang of ["si", "ta"]) {
      const words = require("../../src/i18n/locales/clinics." + lang + ".json");
      const button = (root, key) =>
        root.getByRole("button", { name: words[key], exact: true }).first();
      const doctor = await openClinics(browser, "doctor", lang);
      assert.equal(
        await doctor.locator(".cl h1").innerText(),
        words["Clinic management"],
      );
      await button(doctor.locator(".cl-table"), "Open").click();
      const visit = doctor.locator(".cl-visit");
      await visit
        .locator("label")
        .filter({ hasText: words["Clinical notes"] })
        .locator("textarea")
        .waitFor();
      await button(visit, "Start CKD assessment").waitFor();
      await visit
        .getByText(words["Plan follow-up or referral"], { exact: true })
        .click();
      const task = visit.locator("select[name=kind]");
      await task.selectOption({ label: words.Referral });
      assert.equal(await task.inputValue(), "Referral");
      await doctor.close();
      const page = await openClinics(browser, "super_admin", lang);
      await button(page, "New appointment").click();
      const type = page.locator('.cl-modal select:has(option[value="New"])');
      await type.selectOption({ label: words["Follow-up"] });
      assert.equal(await type.inputValue(), "Follow-up");
      await button(page.locator(".cl-modal"), "Close").click();
      await button(page, "Settings").click();
      await button(page, "Create clinic").click();
      const categories = page.locator("select[name=category] option");
      await categories.nth(1).waitFor({ state: "attached" });
      assert.ok(
        (await categories.allTextContents()).includes(
          words["Nephrology / Renal"],
        ),
      );
      await button(page.locator(".cl-modal"), "Close").click();
      await button(page, "Reports").click();
      await button(page, "Export CSV").waitFor();
      await button(page, "Overview").click();
      await page.locator(".cl-metrics").waitFor();
      const current = page.locator(".cl nav [aria-current=page]");
      await current.hover();
      await page.evaluate(async () => {
        await document.fonts.ready;
        await Promise.all(
          document
            .querySelector(".cl nav [aria-current=page]")
            .getAnimations()
            .map((a) => a.finished),
        );
      });
      assert.equal(
        await current.evaluate((el) => getComputedStyle(el).backgroundColor),
        await button(page, "New appointment").evaluate(
          (el) => getComputedStyle(el).backgroundColor,
        ),
      );
      await page.mouse.move(0, 0);
      await page.screenshot({
        path: path.join(__dirname, lang + ".png"),
        fullPage: true,
        animations: "disabled",
      });
      await page.setViewportSize({ width: 390, height: 844 });
      assert.ok(
        await page.evaluate(
          () =>
            document.documentElement.scrollWidth <=
            document.documentElement.clientWidth,
        ),
        "mobile overflow " + lang,
      );
      await page.close();
      console.log(
        lang,
        "consultation, referral, appointment, category, reports and mobile width passed",
      );
    }
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.error(e.message.slice(0, 400));
  process.exitCode = 1;
});
