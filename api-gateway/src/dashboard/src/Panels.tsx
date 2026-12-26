import { type ReactNode, useState } from "react";
import { Plus, Radio, SlidersHorizontal, PlugZap } from "lucide-react";
import {
	api,
	type Room,
	type Device,
	type Home,
	type Rule,
	type Notice,
	type Summary,
	type Estimate,
	estimate,
	localDate,
	ist,
	money,
	number,
	useText,
} from "./api";

export function Action({
	save,
	title,
	children,
}: {
	save: (data: FormData) => Promise<void>;
	title: string;
	children?: ReactNode;
}) {
	const [error, setError] = useState(""),
		[busy, setBusy] = useState(false);
	return (
		<form
			onSubmit={async (e) => {
				e.preventDefault();
				const form = e.currentTarget;
				setBusy(true);
				setError("");
				try {
					await save(new FormData(form));
					form.reset();
				} catch (e) {
					setError((e as Error).message);
				} finally {
					setBusy(false);
				}
			}}
		>
			{children}
			<button type="submit" className="primary" disabled={busy}>
				{busy ? "…" : title}
			</button>
			{error && <p role="alert">{error}</p>}
		</form>
	);
}

function text(data: FormData, name: string) {
	return String(data.get(name) ?? "").trim();
}
export function CreateHome({ done }: { done: (home: Home) => void }) {
	const t = useText();
	return (
		<article className="setup">
			<h2>{t("Create a household", "घर जोड़ें")}</h2>
			<p>
				{t(
					"Start with a name, then add rooms and energy monitors.",
					"पहले घर का नाम लिखें, फिर कमरे और उपकरण जोड़ें।",
				)}
			</p>
			<Action
				title={t("Create household", "घर बनाएँ")}
				save={async (data) =>
					done(
						await api<Home>("households", "POST", { name: text(data, "name") }),
					)
				}
			>
				<label>
					{t("Household name", "घर का नाम")}
					<input
						required
						name="name"
						maxLength={100}
						placeholder="e.g. Lakeview"
					/>
				</label>
			</Action>
		</article>
	);
}
export function Settings({
	home,
	done,
}: {
	home: Home;
	done: (home: Home) => void;
}) {
	const t = useText();
	const [saved, setSaved] = useState(false);
	return (
		<div className="split">
			<article>
				<h2>{t("Household settings", "घर की सेटिंग")}</h2>
				<p>{home.role} · Asia/Kolkata</p>
				<code>{home.id}</code>
				{["ADMIN", "OWNER"].includes(home.role) && (
					<Action
						key={JSON.stringify(home)}
						title={t("Save changes", "बदलाव सहेजें")}
						save={async (data) => {
							const profile = Object.fromEntries(
								[...data.entries()].filter(([, value]) => value),
							);
							done(
								await api<Home>(`households/${home.id}`, "PATCH", {
									...profile,
									billingCycleDay: Number(profile.billingCycleDay) || undefined,
									sanctionedLoadKw:
										Number(profile.sanctionedLoadKw) || undefined,
								}),
							);
							setSaved(true);
						}}
					>
						<label>
							{t("Household name", "घर का नाम")}
							<input
								required
								maxLength={100}
								name="name"
								defaultValue={home.name}
							/>
						</label>
						<label>
							State code
							<input
								pattern="[A-Z]{2}"
								placeholder="UP"
								name="stateCode"
								defaultValue={home.stateCode ?? ""}
							/>
						</label>
						<label>
							Electricity provider
							<input
								name="discomCode"
								maxLength={32}
								defaultValue={home.discomCode ?? ""}
							/>
						</label>
						<label>
							Sanctioned load (kW)
							<input
								name="sanctionedLoadKw"
								type="number"
								step=".001"
								min=".001"
								defaultValue={home.sanctionedLoadKw ?? ""}
							/>
						</label>
						<label>
							Billing cycle day
							<input
								type="number"
								name="billingCycleDay"
								min={1}
								max={31}
								defaultValue={home.billingCycleDay ?? ""}
							/>
						</label>
						<label>
							Tariff
							<select
								name="tariffProfile"
								defaultValue={home.tariffProfile ?? ""}
							>
								{home.tariffProfile !== "TEST" && (
									<option value="">
										{home.tariffProfile || "Unconfigured"}
									</option>
								)}
								<option value="TEST">TEST · Synthetic demonstration</option>
							</select>
						</label>
					</Action>
				)}
				{saved && <p aria-live="polite">Settings saved</p>}
			</article>
			<CreateHome done={done} />
		</div>
	);
}
type Manager = {
	path: string;
	canEdit: boolean;
	refresh: () => void;
	devices: Device[];
};
export function Devices({
	path,
	canEdit,
	refresh,
	devices,
	rooms,
	summary,
	compact = false,
}: { rooms: Room[]; summary?: Summary; compact?: boolean } & Manager) {
	const t = useText();
	return (
		<div className={compact ? "" : "split"}>
			<article>
				<div className="heading">
					<h2>{t("Devices", "उपकरण")}</h2>
					<span>
						{devices.filter((d) => d.status === "ONLINE").length} /{" "}
						{devices.length} {t("online", "ऑनलाइन")}
					</span>
				</div>
				{!devices.length && (
					<p>
						{t(
							"Register a monitor in Devices to start tracking energy.",
							"उपकरण में मॉनिटर जोड़ें।",
						)}
					</p>
				)}
				{(compact ? devices.slice(0, 4) : devices).map((d) => (
					<div className="device" key={d.id}>
						<div className="line">
							<span className="tile">
								<PlugZap size={19} />
							</span>
							<div className="grow">
								<b>{d.name}</b>
								<small>
									{rooms.find((r) => r.id === d.roomId)?.name ||
										t("Unassigned", "बिना कमरे के")}
								</small>
							</div>
							<span className={`state ${d.status}`}>
								{d.status.toLowerCase()}
							</span>
							<b>{number(summary?.deviceKwh[d.deviceKey], 9)} kWh</b>
						</div>
						{!compact && (
							<details>
								<summary>Connection details</summary>
								<p>Last reading · {ist(d.lastSeenAt)} IST</p>
								<p>
									Broker ·{" "}
									{d.brokerOnline == null
										? "Unknown"
										: d.brokerOnline
											? "Online"
											: "Offline"}{" "}
									· {d.ratedPowerW ?? "—"} W limit
								</p>
								<p>Device key</p>
								<code>{d.deviceKey}</code>
								{canEdit && (
									<Action
										title="Update device"
										save={async (data) => {
											const roomId = text(data, "roomId");
											await api(`devices/${d.id}`, "PATCH", {
												name: text(data, "name"),
												roomId: roomId || undefined,
												unassignRoom: !roomId,
											});
											refresh();
										}}
									>
										<label>
											Name
											<input
												name="name"
												required
												maxLength={100}
												defaultValue={d.name}
											/>
										</label>
										<label>
											Room
											<select name="roomId" defaultValue={d.roomId ?? ""}>
												<option value="">Unassigned</option>
												{rooms.map((r) => (
													<option value={r.id} key={r.id}>
														{r.name}
													</option>
												))}
											</select>
										</label>
									</Action>
								)}
							</details>
						)}
					</div>
				))}
			</article>
			{!compact && canEdit && (
				<article>
					<h2>
						<Plus size={18} />
						{t("Register device", "उपकरण जोड़ें")}
					</h2>
					<Action
						title={t("Add device", "उपकरण जोड़ें")}
						save={async (data) => {
							await api(`${path}/devices`, "POST", {
								name: text(data, "name"),
								type: text(data, "type"),
								capabilities: ["ENERGY_MONITORING"],
								ratedPowerW: Number(data.get("power")) || undefined,
								roomId: text(data, "roomId") || undefined,
							});
							refresh();
						}}
					>
						<label>
							Device name
							<input name="name" required maxLength={100} />
						</label>
						<label>
							Type
							<select name="type">
								<option value="ENERGY_MONITOR">Energy monitor</option>
								<option value="SMART_PLUG">Smart plug</option>
								<option value="WHOLE_HOUSE_METER">Whole-house meter</option>
								<option value="LIGHT">Light</option>
								<option value="THERMOSTAT">Thermostat</option>
								<option value="OTHER">Other</option>
							</select>
						</label>
						<label>
							Assign room
							<select name="roomId">
								<option value="">Unassigned</option>
								{rooms.map((r) => (
									<option key={r.id} value={r.id}>
										{r.name}
									</option>
								))}
							</select>
						</label>
						<label>
							Power limit (W)
							<input type="number" min=".001" step=".001" name="power" />
						</label>
					</Action>
					<p>
						<Radio size={15} /> Use the device key in Connection details to
						provision MQTT.
					</p>
				</article>
			)}
		</div>
	);
}
export function Rooms({
	rooms,
	devices,
	path,
	canEdit,
	refresh,
	summary,
}: Manager & { rooms: Room[]; summary?: Summary }) {
	const t = useText();
	return (
		<div className="split">
			<article>
				<h2>{t("Rooms", "कमरे")}</h2>
				{!rooms.length && <p>{t("No rooms yet.", "अभी कोई कमरा नहीं है।")}</p>}
				{rooms.map((r) => (
					<div className="device" key={r.id}>
						<div className="heading">
							<b>{r.name}</b>
							<b>{number(summary?.roomKwh[r.id])} kWh</b>
						</div>
						<p>
							{devices
								.filter((d) => d.roomId === r.id)
								.map((d) => d.name)
								.join(", ") || "No devices assigned"}
						</p>
						{canEdit && (
							<details>
								<summary>Rename</summary>
								<Action
									title="Save room"
									save={async (data) => {
										await api(`rooms/${r.id}`, "PATCH", {
											name: text(data, "name"),
										});
										refresh();
									}}
								>
									<label>
										New name
										<input
											name="name"
											required
											maxLength={100}
											defaultValue={r.name}
										/>
									</label>
								</Action>
							</details>
						)}
					</div>
				))}
			</article>
			{canEdit && (
				<article>
					<h2>{t("New room", "नया कमरा")}</h2>
					<Action
						title={t("Add room", "कमरा जोड़ें")}
						save={async (data) => {
							await api(`${path}/rooms`, "POST", { name: text(data, "name") });
							refresh();
						}}
					>
						<label>
							Room name
							<input required name="name" maxLength={100} />
						</label>
					</Action>
				</article>
			)}
		</div>
	);
}
export function History({
	events,
	devices,
}: {
	events: Notice[];
	devices: Device[];
}) {
	const t = useText();
	return (
		<article>
			<h2>{t("Recent alerts", "हाल की सूचनाएँ")}</h2>
			{!events.length && <p>{t("No alerts recorded.", "कोई सूचना नहीं है।")}</p>}
			{events.map((e) => (
				<div key={e.id} className="device">
					<b>
						{devices.find((d) => d.id === e.deviceId)?.name ||
							e.periodType ||
							`Device ${e.deviceId}`}{" "}
						· {number(e.observed)} {e.metric === "POWER_W" ? "W" : "kWh"}
					</b>
					<small>
						Limit {number(e.thresholdValue)} · {ist(e.measuredAt)} IST ·{" "}
						{e.delivery}
					</small>
				</div>
			))}
		</article>
	);
}
export function Alerts({
	events,
	devices,
	rules,
	path,
	canEdit,
	refresh,
}: Manager & { events: Notice[]; rules: Rule[] }) {
	const [metric, setMetric] = useState("POWER_W");
	const t = useText();
	return (
		<div className="split">
			<div className="stack">
				<article>
					<h2>
						<SlidersHorizontal size={18} />
						{t("Alert rules", "सूचना नियम")}
					</h2>
					{!rules.length && <p>No rules configured.</p>}
					{rules.map((r) => (
						<div key={r.id} className="device">
							<div className="heading">
								<b>
									{devices.find((d) => d.id === r.deviceId)?.name ||
										r.periodType ||
										"Meter"}{" "}
									· {number(r.thresholdValue)}{" "}
									{r.metric === "POWER_W" ? "W" : "kWh"}
								</b>
								{canEdit ? (
									<Action
										title={r.enabled ? "Pause" : "Enable"}
										save={async () => {
											await api(`alert-rules/${r.id}`, "PATCH", {
												enabled: !r.enabled,
											});
											refresh();
										}}
									/>
								) : (
									<span>{r.enabled ? "Enabled" : "Paused"}</span>
								)}
							</div>
						</div>
					))}
				</article>
				<History events={events} devices={devices} />
			</div>
			{canEdit && (
				<article>
					<h2>{t("Create a rule", "नया नियम")}</h2>
					<Action
						title={t("Add rule", "नियम जोड़ें")}
						save={async (data) => {
							await api(`${path}/alert-rules`, "POST", {
								metric: metric === "POWER_W" ? metric : "ENERGY_KWH",
								deviceId: Number(data.get("device")) || undefined,
								periodType: metric === "POWER_W" ? undefined : metric,
								threshold: Number(data.get("threshold")),
								cooldownSeconds: Number(data.get("cooldown")),
							});
							setMetric("POWER_W");
							refresh();
						}}
					>
						<label>
							Trigger
							<select
								value={metric}
								onChange={(e) => setMetric(e.target.value)}
							>
								<option value="POWER_W">Device power</option>
								<option value="DAILY">Daily energy</option>
								<option value="BILLING_CYCLE">Billing cycle energy</option>
							</select>
						</label>
						{metric === "POWER_W" && (
							<label>
								Device
								<select name="device" required>
									<option value="">Select device</option>
									{devices.map((d) => (
										<option key={d.id} value={d.id}>
											{d.name}
										</option>
									))}
								</select>
							</label>
						)}
						<label>
							Threshold ({metric === "POWER_W" ? "W" : "kWh"})
							<input
								type="number"
								name="threshold"
								min=".000001"
								step="any"
								required
							/>
						</label>
						<label>
							Cooldown (seconds)
							<input
								name="cooldown"
								type="number"
								min="0"
								defaultValue="60"
								required
							/>
						</label>
					</Action>
				</article>
			)}
		</div>
	);
}
export function Bill({
	path,
	start,
	end,
}: {
	path: string;
	start: string;
	end: string;
}) {
	const t = useText();
	const [result, setResult] = useState<Estimate | null>();
	const [period, setPeriod] = useState("");
	return (
		<div className="split">
			<article>
				<h2>{t("Estimate a period", "अवधि का अनुमान")}</h2>
				<p>
					Use the TEST tariff in Settings. Whole-house estimates require a
					complete billing cycle and sanctioned load.
				</p>
				<Action
					title="Calculate estimate"
					save={async (data) => {
						const from = text(data, "start"),
							to = text(data, "end");
						setResult(undefined);
						setPeriod(`${from} → ${to}`);
						setResult(await estimate(path, from, to));
					}}
				>
					<label>
						Start date
						<input
							name="start"
							type="date"
							required
							defaultValue={start}
							max={localDate()}
						/>
					</label>
					<label>
						End date (exclusive)
						<input
							name="end"
							type="date"
							required
							defaultValue={end}
							max={localDate(1)}
						/>
					</label>
				</Action>
			</article>
			<article>
				<h2>{t("Itemized estimate", "अनुमानित विवरण")}</h2>
				<p>{period}</p>
				{result === undefined ? (
					<p>Choose dates and calculate to view charges.</p>
				) : result === null ? (
					<p aria-live="polite">
						Estimate unavailable. Check the tariff, meter coverage and dates.
					</p>
				) : (
					<>
						<p>
							{result.profile} · {result.version} · {result.usage.coverage}
						</p>
						<p>
							{result.scope === "TRACKED_DEVICE_COST"
								? "Tracked devices · excludes fixed charges"
								: "Whole house"}{" "}
							· {number(result.usage.energyKwh, 9)} kWh
						</p>
						{Object.entries({
							"Energy charge": result.charges.energyInr,
							"Fixed charge": result.charges.fixedInr,
							Adjustment: result.charges.adjustmentInr,
							Rebate: -result.charges.rebateInr,
							Total: result.charges.totalInr,
						}).map(([label, value]) => (
							<div className="heading device" key={label}>
								<span>{label}</span>
								<b>{money(value)}</b>
							</div>
						))}
						<p>
							Synthetic demonstration only. Actual utility charges may differ.
						</p>
					</>
				)}
			</article>
		</div>
	);
}
