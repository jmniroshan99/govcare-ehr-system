// Invoked by clinic-api.mjs --with-orders on a fresh synthetic clinic database only.
const { chromium } = require("playwright");
const assert = require("node:assert/strict");
const { openClinics } = require("./clinic-languages.cjs");
module.exports = async function verifyOrders() {
  const browser = await chromium.launch({
    executablePath: "C:/Program Files/Google/Chrome/Application/chrome.exe",
    headless: true,
  });
  try {
    const button = (p, name) =>
      p.getByRole("button", { name, exact: true }).first();
    const admin = await openClinics(browser, "super_admin", "en");
    const table = admin.locator(".cl-table");
    {
      await button(
        table,
        (await button(table, "Call").count()) ? "Call" : "Recall",
      ).click();
      await admin
        .locator(".cl nav [aria-current=page]")
        .filter({ hasText: "Consultations" })
        .waitFor();
      assert.equal(
        await admin.locator(".cl nav [aria-current=page]").innerText(),
        "Consultations",
      );
      const profile = admin.locator(".cl-profile-anchor .cl-profile");
      await button(profile, "Full patient profile").waitFor();
      assert.match(await profile.innerText(), /SYNTH-ENHANCE-11361115/);
      assert.equal(await button(admin, "Start consultation").count(), 0);
      await profile.getByText(/Read-only consultation/).waitFor();
      await profile.getByText("Verified laboratory results").waitFor();
      assert.equal(await profile.locator("input,textarea").count(), 0);
      await button(profile, "Close patient profile").click();
      await table.locator(".cl-profile-name").first().click();
      await button(profile, "Full patient profile").waitFor();
      await table
        .getByRole("button", { name: /More for/ })
        .first()
        .click();
      const dialog = admin.locator(".cl-modal");
      await button(dialog, "Full patient profile").waitFor();
      assert.ok(await dialog.getByText("Doctor workspace").isVisible());
      await admin.emulateMedia({ media: "print" });
      assert.ok(await dialog.locator(".cl-slip-only").isVisible());
      assert.equal(await dialog.locator(".cl-profile").isVisible(), false);
      await admin.emulateMedia({ media: "screen" });
      await button(dialog, "Close").click();
      console.log("Call, Consultations and admin restriction passed");
    }
    await admin.close();
    const p = await openClinics(browser, "doctor", "en");
    p.on("pageerror", (e) => console.log("pageerror", e.message.slice(0, 110)));
    p.on("response", (r) => {
      if (r.status() >= 400) console.log(r.status(), new URL(r.url()).pathname);
    });
    p.setDefaultTimeout(12000);
    await button(p, "Consultations").click();
    const row = p.locator(".cl-table");
    await row.locator("tbody tr").first().waitFor();
    if (await button(row, "Start consultation").count())
      await button(row, "Start consultation").click();
    else await button(row, "Open").click();
    const visit = p.locator(".cl-visit");
    await visit.waitFor();
    const doctorProfile = p.locator(".cl-profile");
    await button(doctorProfile, "Full patient profile").waitFor();
    assert.ok(
      await doctorProfile.getByText("Suggested next steps").isVisible(),
    );
    assert.equal(await doctorProfile.locator(".cl-orders button").count(), 3);
    const note = visit
      .locator("label")
      .filter({ hasText: "Clinical notes" })
      .locator("textarea");
    await note.fill("Synthetic clinic order verification");
    await visit
      .locator("label")
      .filter({ hasText: "Clinical diagnosis" })
      .locator("input")
      .fill("Synthetic indication");
    assert.ok((await visit.innerText()).includes("146"));
    await p.getByText("Saved", { exact: true }).first().waitFor();
    console.log("Assigned doctor, vitals and draft passed");
    const linked = new Set();
    for (const section of ["Laboratory", "Radiology", "Pharmacy"]) {
      await button(p.locator(".cl-orders"), section).click();
      await p
        .getByText("Return to clinic consultation", { exact: false })
        .first()
        .waitFor();
      if (section !== "Pharmacy") {
        const isLab = section === "Laboratory";
        const item = isLab ? "Full Blood Count" : "Chest X-ray";
        const search = p.getByPlaceholder(
          isLab
            ? "Search laboratory test name or code"
            : "Search imaging study or code",
        );
        await search.fill(item);
        await p.getByRole("option").filter({ hasText: item }).first().click();
        await button(p, isLab ? "Add test" : "Add study").click();
      } else {
        assert.equal(
          await p.locator("#prescription-diagnosis").inputValue(),
          "Synthetic indication",
        );
        await p.locator("#prescription-medicine").click();
        await p.locator("[role=listbox] [role=option]:visible").first().click();
        await p.locator("#prescription-dose").fill("Synthetic test dose");
        await p.locator("#prescription-frequency").click();
        await p.locator("[role=listbox] [role=option]:visible").first().click();
        await p.locator("#prescription-duration").fill("QA only");
        await button(p, "Add to prescription").click();
        await p
          .locator("#prescription-signature")
          .fill("Synthetic test doctor");
      }
      const endpoint =
        section === "Pharmacy"
          ? "/api/prescriptions"
          : "/api/" + section.toLowerCase() + "/orders";
      const [res] = await Promise.all([
        p.waitForResponse(
          (r) =>
            r.request().method() === "POST" &&
            new URL(r.url()).pathname === endpoint,
        ),
        button(
          p,
          section === "Pharmacy"
            ? "Sign and send to Pharmacy"
            : "Send 1 to " + section,
        ).click(),
      ]);
      if (!res.ok())
        throw Error(
          section + " " + res.status() + " " + (await res.text()).slice(0, 170),
        );
      await p
        .getByText(
          section === "Pharmacy"
            ? "Prescription sent to Pharmacy."
            : "Order sent to " + section + ".",
          { exact: true },
        )
        .first()
        .waitFor();
      const payload = res.request().postDataJSON();
      assert.ok(
        payload.patientUuid && payload.visitUuid && payload.consultationUuid,
      );
      linked.add(
        [payload.patientUuid, payload.visitUuid, payload.consultationUuid].join(
          "/",
        ),
      );
      await p
        .getByText("Return to clinic consultation", { exact: false })
        .first()
        .click();
      await note.waitFor();
      assert.equal(
        await note.inputValue(),
        "Synthetic clinic order verification",
      );
    }

    assert.equal(linked.size, 1);
    const group = p.locator('section[aria-label="Orders for this visit"]');
    await group.locator("article").nth(2).waitFor();
    assert.equal(await group.locator("article").count(), 3);
    console.log(
      "All three departments received orders linked to the same consultation",
    );
    await button(p.locator(".cl-orders"), "Laboratory").click();
    await p
      .getByText("Return to clinic consultation", { exact: false })
      .first()
      .waitFor();
    const url = new URL(p.url());
    url.searchParams.set("patient", "00000000-0000-0000-0000-000000000001");
    await p.goto(url.href);
    await p
      .getByText("This clinic consultation is unavailable or has changed.")
      .waitFor();
    assert.equal(await button(p, "Add test").count(), 0);
    console.log("Wrong patient blocked");
  } finally {
    await browser.close();
  }
};
