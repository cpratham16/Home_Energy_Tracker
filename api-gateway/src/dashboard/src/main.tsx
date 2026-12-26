import { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import {
	LayoutDashboard,
	ChartNoAxesCombined,
	Plug,
	DoorOpen,
	ReceiptText,
	Bell,
	Settings as Gear,
	House,
	Menu,
	LogOut,
	Languages,
	RefreshCw,
	ChevronDown,
	Plus,
	HousePlug,
} from "lucide-react";
import {
	api,
	estimate,
	signIn,
	signOut,
	range,
	Language,
	useText,
	useLive,
	ist,
	type Home,
	type Device,
	type Room,
	type Bucket,
	type Notice,
	type Rule,
	type Estimate,
} from "./api";
import { Metrics, Chart, Breakdown } from "./Charts";
import {
	CreateHome,
	Rooms,
	Devices,
	Settings,
	Alerts,
	History,
	Bill,
} from "./Panels";
import "@fontsource-variable/manrope";
import "@fontsource/noto-sans-devanagari/devanagari-400.css";
import "./style.css";

const sections = [
	["Overview", "अवलोकन", LayoutDashboard],
	["Analytics", "विश्लेषण", ChartNoAxesCombined],
	["Rooms", "कमरे", DoorOpen],
	["Devices", "उपकरण", Plug],
	["Estimates", "अनुमान", ReceiptText],
	["Alerts", "सूचनाएँ", Bell],
	["Settings", "सेटिंग", Gear],
] as const;
type Section = (typeof sections)[number][0];
type Extra = {
	rooms: Room[];
	devices: Device[];
	events: Notice[];
	rules: Rule[];
	buckets: Bucket[];
	cost: Estimate | null;
};
function Brand() {
	return (
		<div className="brand">
			<span>
				<HousePlug size={24} />
			</span>
			Home Energy
		</div>
	);
}
function Workspace({
	home,
	page,
	go,
	update,
}: {
	home: Home;
	page: Section;
	go: (p: Section) => void;
	update: (h: Home) => void;
}) {
	const [days, setDays] = useState(1);
	const [revision, setRevision] = useState(0);
	const [extra, setExtra] = useState<Extra>();
	const [issue, setIssue] = useState("");
	const { summary, mode, error } = useLive(home.id, days, revision);
	const path = `households/${home.id}`;
	const signature = JSON.stringify(summary);
	const t = useText();
	const refresh = () => setRevision((r) => r + 1);
	useEffect(() => {
		let cancelled = false;
		async function load() {
			const { start, end, query } = range(days);
			try {
				const [rooms, devices, events, rules, buckets, cost] =
					await Promise.all([
						api<Room[]>(`${path}/rooms`),
						api<Device[]>(`${path}/devices`),
						api<Notice[]>(`${path}/alerts?limit=50`),
						api<Rule[]>(`${path}/alert-rules`),
						api<Bucket[]>(
							`${path}/energy/series${query}&interval=${days === 1 ? "hour" : "day"}`,
						),
						estimate(path, start, end),
					]);
				if (!cancelled) {
					setExtra({ rooms, devices, events, rules, buckets, cost });
					setIssue("");
				}
			} catch (e) {
				if (!cancelled) {
					setIssue((e as Error).message);
					setExtra(undefined);
				}
			}
		}
		if (signature && revision >= 0) load();
		const timer = window.setInterval(load, 30000);
		return () => {
			cancelled = true;
			clearInterval(timer);
		};
	}, [path, days, signature, revision]);
	const section = sections.find((s) => s[0] === page) ?? sections[0];
	const date = ist(new Date().toISOString(), {
		weekday: "long",
		day: "numeric",
		month: "long",
		year: "numeric",
	});
	const manager = {
		path,
		canEdit: ["OWNER", "ADMIN"].includes(home.role),
		refresh,
		devices: extra?.devices ?? [],
	};
	const overview = page === "Overview" || page === "Analytics";
	return (
		<>
			<div className="pagehead">
				<div>
					<h1>{t(section[0], section[1])}</h1>
					<span>{date} · IST</span>
				</div>
				<div className="actions">
					<span className={`connection ${mode}`} aria-live="polite">
						{mode === "Live" ? t("Live", "लाइव") : mode}
					</span>
					{page !== "Settings" && page !== "Alerts" && (
						<select
							aria-label="Period"
							value={days}
							onChange={(e) => {
								setDays(Number(e.target.value));
								setExtra(undefined);
							}}
						>
							<option value={1}>{t("Today", "आज")}</option>
							<option value={7}>{t("Last 7 days", "पिछले 7 दिन")}</option>
							<option value={30}>{t("Last 30 days", "पिछले 30 दिन")}</option>
						</select>
					)}
					<button
						type="button"
						className="icon refresh"
						aria-label="Refresh"
						onClick={refresh}
					>
						<RefreshCw size={17} />
					</button>
				</div>
			</div>
			{(error || issue) && (
				<p role="alert">
					{error || issue}{" "}
					<button type="button" onClick={refresh}>
						Retry
					</button>
				</p>
			)}
			{page === "Settings" ? (
				<Settings home={home} done={update} />
			) : !extra || !summary ? (
				!error && !issue && <p aria-live="polite">Loading…</p>
			) : (
				<>
					{overview && (
						<>
							<Metrics data={summary} days={days} cost={extra.cost} />
							<div className="coverage">
								<span className={`dot ${summary.coverage}`} />
								{t("Coverage", "कवरेज")} ·{" "}
								{summary.coverage.toLowerCase().replaceAll("_", " ")}{" "}
								{summary.pending > 0 && ` · ${summary.pending} pending`}
								<span>
									{summary.energyKwh == null
										? t("Waiting for telemetry", "रीडिंग का इंतज़ार")
										: t(
												"Gaps are shown as dashes",
												"खाली समय को डैश से दिखाया गया है",
											)}
								</span>
							</div>
							<div className="split">
								<Chart buckets={extra.buckets} days={days} />
								<Breakdown
									data={summary}
									rooms={extra.rooms}
									open={() => go("Rooms")}
								/>
							</div>
							{page === "Overview" ? (
								<div className="split">
									<Devices
										{...manager}
										summary={summary}
										rooms={extra.rooms}
										compact
									/>
									<History
										events={extra.events.slice(0, 3)}
										devices={extra.devices}
									/>
								</div>
							) : (
								<Devices
									{...manager}
									summary={summary}
									rooms={extra.rooms}
									compact={false}
									canEdit={false}
								/>
							)}
						</>
					)}
					{page === "Estimates" && (
						<Bill key={days} path={path} {...range(days)} />
					)}
					{page === "Devices" && (
						<Devices {...manager} rooms={extra.rooms} summary={summary} />
					)}
					{page === "Rooms" && (
						<Rooms {...manager} rooms={extra.rooms} summary={summary} />
					)}
					{page === "Alerts" && (
						<Alerts {...manager} events={extra.events} rules={extra.rules} />
					)}
				</>
			)}
		</>
	);
}

function Dashboard({ name, initial }: { name: string; initial: Home[] }) {
	const [homes, setHomes] = useState(initial);
	const [selected, select] = useState(initial[0]?.id ?? "");
	const [page, setPage] = useState<Section>("Overview");
	const [hi, setHi] = useState(localStorage.getItem("het-language") === "hi");
	const [menu, setMenu] = useState(false);
	const home = homes.find((h) => h.id === selected);
	function go(p: Section) {
		setPage(p);
		setMenu(false);
	}
	function update(h: Home) {
		setHomes((prev) =>
			prev.some((item) => item.id === h.id)
				? prev.map((item) => (item.id === h.id ? h : item))
				: [...prev, h],
		);
		if (h.id !== selected) {
			select(h.id);
			go("Overview");
		}
	}
	useEffect(() => {
		document.documentElement.lang = hi ? "hi-IN" : "en-IN";
		localStorage.setItem("het-language", hi ? "hi" : "en");
	}, [hi]);
	return (
		<Language.Provider value={hi}>
			<div className={`app ${menu ? "open" : ""}`}>
				<a className="skip" href="#content">
					Skip navigation
				</a>
				{menu && (
					<button
						type="button"
						className="shade"
						aria-label="Close navigation"
						onClick={() => setMenu(false)}
					/>
				)}
				<aside>
					<Brand />
					<div className="group">{hi ? "मेन्यू" : "Workspace"}</div>
					<nav>
						{sections.map(([label, hindi, Icon]) => (
							<button
								key={label}
								disabled={!home}
								type="button"
								aria-current={page === label ? "page" : undefined}
								onClick={() => go(label)}
							>
								<Icon size={19} />
								{hi ? hindi : label}
							</button>
						))}
					</nav>
					<div className="account">
						<span className="avatar">{name[0].toUpperCase()}</span>
						<div className="grow">
							<b>{name}</b>
							<small>{home?.role.toLowerCase()}</small>
						</div>
						<button
							type="button"
							className="icon"
							onClick={() => signOut()}
							aria-label="Sign out"
						>
							<LogOut size={17} />
						</button>
					</div>
				</aside>
				<div className="body">
					<header>
						<button
							type="button"
							className="icon menu"
							onClick={() => setMenu(!menu)}
							aria-label="Menu"
							aria-expanded={menu}
						>
							<Menu size={22} />
						</button>
						<div className="picker">
							<House size={18} />
							<select
								aria-label="Household"
								value={selected}
								onChange={(e) => {
									select(e.target.value);
									go("Overview");
								}}
							>
								{homes.map((h) => (
									<option key={h.id} value={h.id}>
										{h.name}
									</option>
								))}
								<option value="">+ {hi ? "घर जोड़ें" : "New household"}</option>
							</select>
							<ChevronDown size={15} />
						</div>
						<button
							type="button"
							className="language"
							onClick={() => setHi(!hi)}
						>
							<Languages size={17} />
							{hi ? "English" : "हिन्दी"}
						</button>
						{home && (
							<button
								type="button"
								className="icon"
								aria-label="Notifications"
								onClick={() => go("Alerts")}
							>
								<Bell size={19} />
							</button>
						)}
					</header>
					<main id="content">
						{home ? (
							<Workspace
								home={home}
								key={home.id}
								page={page}
								go={go}
								update={update}
							/>
						) : (
							<div className="welcome">
								<img src="/dashboard/house.svg" alt="" />
								<h1>{hi ? "स्वागत है" : "Welcome to Home Energy"}</h1>
								<CreateHome done={update} />
								{homes.length > 0 && (
									<button type="button" onClick={() => select(homes[0].id)}>
										<Plus size={16} /> Return to {homes[0].name}
									</button>
								)}
							</div>
						)}
					</main>
				</div>
			</div>
		</Language.Provider>
	);
}
const root = createRoot(document.getElementById("root") as HTMLElement);
root.render(
	<div className="welcome">
		<Brand />
		<p aria-live="polite">Connecting to Keycloak…</p>
	</div>,
);
signIn()
	.then(async (name) =>
		root.render(
			<Dashboard name={name} initial={await api<Home[]>("households")} />,
		),
	)
	.catch(() =>
		root.render(
			<div className="welcome">
				<Brand />
				<p role="alert">
					Could not open your workspace. Check sign-in and service availability.
				</p>
				<button
					type="button"
					className="primary"
					onClick={() => location.replace("/dashboard/")}
				>
					Try again
				</button>
			</div>,
		),
	);
