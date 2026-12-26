import { Activity, ArrowUpRight, IndianRupee, Zap } from "lucide-react";
import {
	type Bucket,
	type Summary,
	type Room,
	type Estimate,
	ist,
	number,
	money,
	useText,
} from "./api";

export function Metrics({
	data,
	cost,
	days,
}: {
	data: Summary;
	cost?: Estimate | null;
	days: number;
}) {
	const t = useText();
	const stale = data.latestAt && Date.now() - Date.parse(data.latestAt) > 90000;
	return (
		<div className="metrics">
			<article className="hero">
				<div className="caption">
					<Zap size={17} />
					{t("Latest power", "ताज़ा पावर")}
				</div>
				<strong data-testid="power">
					{number(data.latestPowerW, 3)} <small>W</small>
				</strong>
				<div className="note">
					{data.latestAt
						? (stale ? t("Stale · ", "पुराना · ") : "") + ist(data.latestAt)
						: t("Awaiting a reading", "रीडिंग का इंतज़ार")}
				</div>
				<img src="/dashboard/house.svg" alt="" />
			</article>
			<article>
				<div className="caption">
					<Activity size={17} />
					{t("Consumption", "खपत")}
				</div>
				<strong data-testid="energy">
					{number(data.energyKwh, 9)} <small>kWh</small>
				</strong>
				<div className="note">
					{data.scope === "WHOLE_HOUSE"
						? t("Whole house", "पूरा घर")
						: t("Tracked devices", "ट्रैक किए गए उपकरण")}{" "}
					· {days === 1 ? t("Today", "आज") : days + t(" days", " दिन")}
				</div>
			</article>
			<article>
				<div className="caption">
					<IndianRupee size={17} />
					{t("Estimated cost", "अनुमानित लागत")}
				</div>
				<strong data-testid="cost">{money(cost?.charges.totalInr)}</strong>
				<div className="note">
					{cost
						? t(`Demo tariff · ${cost.profile}`, `डेमो दर · ${cost.profile}`)
						: t("See estimate requirements", "अनुमान की शर्तें देखें")}
				</div>
			</article>
		</div>
	);
}
export function Chart({ buckets, days }: { buckets: Bucket[]; days: number }) {
	const t = useText();
	const peak = Math.max(0, ...buckets.map((b) => b.energyKwh || 0));
	const scale = peak ? 10 ** Math.floor(Math.log10(peak)) : 1;
	const max = peak ? Math.ceil(peak / scale) * scale : 1;
	return (
		<article className="chart">
			<div className="heading">
				<h2>{t("Energy usage", "ऊर्जा खपत")}</h2>
				<span>
					kWh · {days === 1 ? t("Hourly", "प्रति घंटा") : t("Daily", "प्रतिदिन")}
				</span>
			</div>
			<div className="plot">
				{[4, 3, 2, 1, 0].map((n) => (
					<div className="gridline" key={n} style={{ bottom: `${n * 25}%` }}>
						<span>{number((n * max) / 4, 9)}</span>
					</div>
				))}
				<div className="bars">
					{buckets.map((b, i) => {
						const time = ist(
							b.start,
							days === 1
								? { hour: "numeric" }
								: { day: "numeric", month: "short" },
						);
						const label =
							time +
							" · " +
							(b.energyKwh == null
								? t("No data", "डेटा नहीं")
								: `${number(b.energyKwh, 9)} kWh`) +
							" · " +
							b.coverage;
						return (
							<div className="slot" key={b.start}>
								<span
									className={b.energyKwh == null ? "bar missing" : "bar"}
									style={{ height: `${((b.energyKwh || 0) / max) * 100}%` }}
								/>
								<span
									className={
										"tip " +
										(i < 4 ? "left" : i > buckets.length - 5 ? "right" : "")
									}
								>
									{label}
								</span>
								{i % (days === 1 ? 4 : days === 7 ? 1 : 5) === 0 && (
									<span className="tick">{time}</span>
								)}
							</div>
						);
					})}
				</div>
				{!buckets.some((b) => b.energyKwh != null) && (
					<b className="no-data">
						{t("No readings in this period", "इस अवधि में कोई रीडिंग नहीं")}
					</b>
				)}
			</div>
			<details>
				<summary>{t("View data table", "डेटा तालिका देखें")}</summary>
				<div className="scroll">
					<table>
						<thead>
							<tr>
								<th>IST</th>
								<th>kWh</th>
								<th>{t("Coverage", "कवरेज")}</th>
							</tr>
						</thead>
						<tbody>
							{buckets.map((b) => (
								<tr key={b.start}>
									<td>{ist(b.start)}</td>
									<td>{number(b.energyKwh, 9)}</td>
									<td>{b.coverage}</td>
								</tr>
							))}
						</tbody>
					</table>
				</div>
			</details>
		</article>
	);
}
const colors = [
	"#6455dc",
	"#14ae94",
	"#ffa148",
	"#71acfb",
	"#e77097",
	"#9eafbe",
];
export function Breakdown({
	data,
	rooms,
	open,
}: {
	data: Summary;
	rooms: Room[];
	open: () => void;
}) {
	const t = useText();
	const entries = Object.entries(data.roomKwh).sort((a, b) => b[1] - a[1]);
	const total = entries.reduce((a, b) => a + b[1], 0);
	const rows = entries.map(([key, value], i) => ({
		key,
		name:
			rooms.find((r) => r.id === key)?.name ||
			(key === "UNASSIGNED"
				? t("Unassigned", "बिना कमरे के")
				: t("Former room", "पुराना कमरा")),
		value,
		color: colors[i % colors.length],
	}));
	let cursor = 0;
	const gradient = total
		? rows
				.map(({ value, color }) => {
					const start = cursor;
					cursor += (value / total) * 360;
					return `${color} ${start}deg ${cursor}deg`;
				})
				.join(",")
		: "#eceef5 0deg 360deg";
	return (
		<article>
			<div className="heading">
				<h2>{t("Usage by room", "कमरे के अनुसार")}</h2>
				<button
					type="button"
					aria-label="View rooms"
					className="icon"
					onClick={open}
				>
					<ArrowUpRight size={18} />
				</button>
			</div>
			<div
				className="donut"
				style={{ background: `conic-gradient(${gradient})` }}
			>
				<div>
					<b>{entries.length ? number(total, 4) : "—"}</b>kWh
				</div>
			</div>
			{rows.map((r) => (
				<div className="legend" key={r.key}>
					<i style={{ background: r.color }} />
					{r.name}
					<b>{number(r.value, 6)} kWh</b>
				</div>
			))}
			{!rows.length && (
				<p>
					{t(
						"Room totals use readings from individual devices.",
						"कमरे की खपत के लिए उपकरणों की रीडिंग चाहिए।",
					)}
				</p>
			)}
			{data.scope === "WHOLE_HOUSE" && (
				<p>Submeters only · excludes whole-house feed</p>
			)}
		</article>
	);
}
