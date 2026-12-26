// Run via scripts/verify-phase1a.ps1 -Dashboard against disposable fixtures only.
import { chromium } from "playwright-core";
import { execFileSync } from "node:child_process";
import { strict as assert } from "node:assert";
import { join } from "node:path";

const env = process.env;
const base = env.HET_GATEWAY;
assert.match(base, /^http:\/\/127\.0\.0\.1:\d+$/);
assert.match(env.HET_TEST_BROKER, /^[a-f0-9]{64}$/);
const browser = await chromium.launch({
	channel: env.HET_BROWSER || "chrome",
	headless: true,
});
const page = await browser.newPage({ viewport: { width: 1440, height: 960 } });
page.setDefaultTimeout(18000);
const button = (name) => page.getByRole("button", { name, exact: true });
const label = (name) => page.getByLabel(name, { exact: true });
const text = (name) =>
	page
		.getByText(name, { exact: true })
		.filter({ visible: true })
		.first()
		.waitFor();
const shot = (name) =>
	page.screenshot({
		path: join(env.HET_TEST_OUTPUT, name + ".png"),
		fullPage: true,
	});
const nav = async (name) => {
	if (await button("Menu").isVisible()) await button("Menu").click();
	await page.locator("nav").getByRole("button", { name, exact: true }).click();
	await page.getByRole("heading", { level: 1, name, exact: true }).waitFor();
};
const fits = async () =>
	assert.ok(
		await page.evaluate(
			() => document.documentElement.scrollWidth <= window.innerWidth,
		),
		"Horizontal overflow",
	);
const errors = [];
let authenticated = false;
page.on("pageerror", (e) => errors.push(e.name));
page.on("request", (request) => {
	const url = new URL(request.url());
	if (url.pathname.startsWith("/api/v1/live/")) {
		if (url.search.includes("token")) errors.push("token in URL");
		if (request.headers().authorization?.startsWith("Bearer "))
			authenticated = true;
	}
});
page.on("response", (r) => {
	const url = new URL(r.url());
	if (r.status() >= 400) console.log("Browser HTTP", url.pathname, r.status());
});
try {
	await page.goto(base + "/");
	await page.locator("#username").fill("resident");
	await page.locator("#password").fill(env.HET_PASSWORD);
	await page.locator("#kc-login").click();
	await text("Live");
	await label("Period").selectOption("7");
	const energy = page.getByTestId("energy");
	await energy.filter({ hasText: env.HET_EXPECTED + " kWh" }).waitFor();
	await text("Live");
	assert.ok(authenticated);
	assert.equal((await page.getByTestId("cost").textContent()).trim(), "₹0.09");
	await page.getByText(/Coverage · partial/i).waitFor();
	console.log("PASS OIDC, bearer SSE, MQTT summary, coverage and estimate");
	execFileSync(
		"docker",
		[
			"run",
			"--rm",
			"--network",
			"container:" + env.HET_TEST_BROKER,
			"-e",
			"MQTT_PASSWORD",
			"het-simulator:phase2",
			"--host",
			"127.0.0.1",
			"--home-key",
			env.HET_TEST_HOME,
			"--device-key",
			env.HET_TEST_DEVICE,
			"--initial-energy-wh",
			"1050",
			"--count",
			"1",
		],
		{ windowsHide: true, timeout: 25000 },
	);
	await energy.filter({ hasText: "0.05 kWh" }).waitFor();
	await page.getByTestId("cost").filter({ hasText: "₹0.15" }).waitFor();
	await text("Live");
	await fits();
	await page.locator(".skip").focus();
	await page.keyboard.press("Enter");
	await page.keyboard.press("Tab");
	assert.equal(
		await page.evaluate(() =>
			document.activeElement?.getAttribute("aria-label"),
		),
		"Period",
	);
	await page.locator("h1").click();
	await shot("overview");
	console.log("PASS MQTT to live browser update, 0.05 kWh and INR 0.15");
	await nav("Analytics");
	await page.getByText("View data table").click();
	const cells = page.locator("tbody tr td:nth-child(2)");
	await cells.first().waitFor();
	const dailyTotals = await cells.allTextContents();
	assert.equal(dailyTotals.length, 7);
	const total = dailyTotals.reduce(
		(sum, n) => sum + (n === "—" ? 0 : Number(n)),
		0,
	);
	assert.equal(Math.round(total * 1e9), 50000000);
	await nav("Estimates");
	await button("Calculate estimate").click();
	await text("₹0.15");
	await text("Total");
	await nav("Alerts");
	await page.getByText(/Limit 800/).waitFor();
	await nav("Overview");
	await page.setViewportSize({ width: 390, height: 844 });
	await fits();
	await shot("mobile");
	await button("हिन्दी").click();
	await page.getByRole("heading", { name: "अवलोकन", level: 1 }).waitFor();
	await button("English").click();
	await nav("Devices");
	await text("Lab meter");
	await fits();
	console.log(
		"PASS analytics, itemized cost, alert history, mobile navigation and Hindi labels",
	);
	await page.setViewportSize({ width: 1280, height: 900 });
	await label("Household").selectOption("");
	await label("Household name").fill("Lakeview");
	await button("Create household").click();
	await text("No readings in this period");
	await nav("Rooms");
	await label("Room name").fill("Kitchen");
	await button("Add room").click();
	await text("Kitchen");
	await nav("Devices");
	await label("Device name").fill("Oven");
	await page
		.locator('select[name="roomId"]')
		.selectOption({ label: "Kitchen" });
	await label("Power limit (W)").fill("1600");
	await button("Add device").click();
	await text("Oven");
	await page.getByText("Connection details", { exact: true }).click();
	await text("Device key");
	await nav("Settings");
	await page.locator('input[name="billingCycleDay"]').fill("15");
	await page.locator('select[name="tariffProfile"]').selectOption("TEST");
	await button("Save changes").click();
	await text("Settings saved");
	await nav("Alerts");
	await page.locator('select[name="device"]').selectOption({ label: "Oven" });
	await page.locator('input[name="threshold"]').fill("900");
	await button("Add rule").click();
	await button("Pause").click();
	await button("Enable").waitFor();
	console.log(
		"PASS household registration, room, device, settings and alert rule create/pause",
	);
	await page.route("**/api/v1/live/**", (route) => route.abort());
	await label("Household").selectOption({ label: "MQTT lab" });
	await label("Period").selectOption("7");
	await text("Polling");
	await energy.filter({ hasText: "0.05 kWh" }).waitFor();
	await page.unroute("**/api/v1/live/**");
	await button("Refresh").click();
	await text("Live");
	assert.deepEqual(errors, []);
	console.log("PASS REST fallback, live recovery and no browser exceptions");
	await button("Sign out").click();
	await page.locator("#username").waitFor();
	console.log("PASS sign out");
} catch (e) {
	console.error("Failed at", new URL(page.url()).pathname, "errors", errors);
	if (page.url().startsWith(base + "/")) await shot("failed");
	console.error(
		e.name,
		e.message
			.split("\n")
			.slice(0, 5)
			.join("\n")
			.replace(/https?:\S+/g, "[url]"),
	);
	process.exitCode = 1;
} finally {
	await browser.close();
}
