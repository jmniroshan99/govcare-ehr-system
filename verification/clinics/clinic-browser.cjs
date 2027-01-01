const { chromium } = require("playwright");
const assert = require("node:assert/strict");

async function checkArchiveErrors(page) {
  const archive = page.locator(".cl-visit .ckd-archive");
  await archive.getByRole("button", { name: /Generated Reports/ }).click();
  const actions = archive.locator(".ckd-report-actions").first();
  const draft = page
    .locator(".cl-visit label")
    .filter({ hasText: "Clinical notes" })
    .locator("textarea");
  const saved = await draft.inputValue();
  for (const generate of [false, true]) {
    const url = generate
      ? "**/api/ai-cdss/ckd/assessments/*/report"
      : "**/api/ai-cdss/ckd/assessments/*";
    let attempts = 0;
    const unavailable = async (route) => {
      attempts++;
      await route.fulfill({
        status: 503,
        json: { message: "Synthetic service outage" },
      });
    };
    await page.route(url, unavailable);
    try {
      await actions
        .getByRole("button", {
          name: generate ? "Generate 2-Page PDF" : "Assessment",
          exact: true,
        })
        .click();
      if (generate)
        await page
          .getByRole("dialog")
          .getByRole("button", { name: "Generate 2-Page PDF" })
          .click();
      await archive.getByRole("alert").waitFor();
      assert.equal(attempts, 1);
      assert.equal(await draft.inputValue(), saved);
      assert.equal(await page.getByRole("dialog").count(), 0);
      assert.equal(await archive.locator(".ckd-report-actions").count(), 1);
    } finally {
      await page.unroute(url, unavailable);
    }
  }
  await archive.getByRole("button", { name: /Generated Reports/ }).click();
  console.log(
    "Simulated assessment read and PDF generation failures preserved the draft and saved report",
  );
}
(async () => {
  const browser = await chromium.launch({
    executablePath: "C:/Program Files/Google/Chrome/Application/chrome.exe",
    headless: true,
  });
  try {
    const page = await browser.newPage({
      viewport: { width: 1520, height: 960 },
    });
    page.on("pageerror", (e) => console.log("page", e.message.slice(0, 190)));
    page.on("response", (r) => {
      if (r.status() >= 400)
        console.log(r.status(), r.url().split("?")[0].slice(0, 125));
    });
    const data = await (
      await fetch("http://127.0.0.1:56785/api/auth/local-login", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({
          email: "doctor@clinic.test",
          password: process.env.CLINIC_TEST_PASSWORD,
        }),
      })
    ).json();
    await page.addInitScript((d) => {
      localStorage.setItem("govcare-theme", "dark");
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
    }, data);
    page.setDefaultTimeout(12000);
    await page.goto("http://127.0.0.1:56786/clinics");
    await page.locator(".cl-metrics").waitFor();

    const screenshot = async (name) =>
      await page.screenshot({
        path: "verification/clinics/" + name + ".png",
        fullPage: true,
      });
    await page.locator(".cl-metrics").waitFor();
    await screenshot("overview");
    await page
      .locator(".cl-table")
      .getByRole("button", { name: "Open", exact: true })
      .first()
      .click();
    await page.locator(".cl-visit").waitFor();
    await page.waitForTimeout(350);
    await page.evaluate(() => window.scrollTo(0, 0));
    await page.waitForTimeout(450);
    await screenshot("visit");
    await page
      .locator(".cl-visit label")
      .filter({ hasText: "Clinical notes" })
      .locator("textarea")
      .fill("Synthetic consultation. Verified on return from CKD.");
    await page.getByRole("button", { name: "Start CKD assessment" }).click();
    await page
      .getByText("Return to clinic consultation", { exact: false })
      .waitFor();
    await page.waitForTimeout(750);
    console.log(
      "patient context",
      page.url().includes("clinicAppointment="),
      (await page.locator("body").innerText()).includes("SYNTHETIC"),
    );
    await page
      .getByText("Return to clinic consultation", { exact: false })
      .click();
    await page.locator(".cl-visit").waitFor();
    await page
      .locator(".cl-visit label")
      .filter({ hasText: "Clinical notes" })
      .locator("textarea")
      .waitFor();
    if (
      (await page
        .locator(".cl-visit label")
        .filter({ hasText: "Clinical notes" })
        .locator("textarea")
        .inputValue()) !==
      "Synthetic consultation. Verified on return from CKD."
    )
      throw Error("draft was not restored");
    console.log("Draft restored");
    await checkArchiveErrors(page);
    await page.getByRole("button", { name: "Clinic queue" }).click();
    await page.setViewportSize({ width: 390, height: 844 });
    await page.waitForTimeout(500);
    console.log(
      "Mobile width",
      await page.evaluate(() => [
        document.documentElement.scrollWidth,
        document.documentElement.clientWidth,
      ]),
    );
    await screenshot("mobile");
  } finally {
    await browser.close();
  }
})().catch((e) => {
  console.log(e.message.slice(0, 320));
  process.exitCode = 1;
});
