import Keycloak from "keycloak-js";
import { createContext, useContext, useEffect, useState } from "react";

export type Home = {
	id: string;
	name: string;
	role: string;
	billingCycleDay?: number;
	tariffProfile?: string;
	sanctionedLoadKw?: number;
	stateCode?: string;
	discomCode?: string;
};
export type Room = { id: string; name: string };
export type Device = {
	id: number;
	deviceKey: string;
	roomId: string | null;
	name: string;
	type: string;
	status: string;
	lastSeenAt: string | null;
	ratedPowerW: number | null;
	brokerOnline: boolean | null;
};
export type Rule = {
	id: number;
	deviceId: number;
	metric: string;
	thresholdValue: number;
	enabled: boolean;
	periodType: string;
	cooldownSeconds: number;
};
export type Notice = Rule & {
	measuredAt: string;
	observed: number;
	delivery: string;
};
export type Summary = {
	energyKwh: number | null;
	latestPowerW: number | null;
	latestAt: string | null;
	coverage: string;
	scope: string;
	pending: number;
	deviceKwh: Record<string, number>;
	roomKwh: Record<string, number>;
	from: string;
	to: string;
};
export type Bucket = {
	start: string;
	energyKwh: number | null;
	coverage: string;
};
export type Estimate = {
	usage: Summary;
	scope: string;
	profile: string;
	version: string;
	charges: {
		energyInr: number;
		fixedInr: number;
		adjustmentInr: number;
		rebateInr: number;
		totalInr: number;
	};
};
export const Language = createContext(false);
export function useText() {
	const hi = useContext(Language);
	return (en: string, hindi: string) => (hi ? hindi : en);
}
export function number(n: number | null | undefined, max = 6) {
	return n == null
		? "—"
		: n.toLocaleString("en-IN", { maximumFractionDigits: max });
}
export function money(n: number | undefined) {
	return n == null
		? "—"
		: n.toLocaleString("en-IN", { style: "currency", currency: "INR" });
}
export function localDate(offset = 0) {
	return new Date(Date.now() + 19800000 + offset * 86400000)
		.toISOString()
		.slice(0, 10);
}
export function ist(
	s: string | null | undefined,
	opts: Intl.DateTimeFormatOptions = {
		day: "numeric",
		month: "short",
		hour: "numeric",
		minute: "2-digit",
	},
) {
	return s
		? new Date(s).toLocaleString("en-IN", { ...opts, timeZone: "Asia/Kolkata" })
		: "—";
}
export function range(days: number) {
	const start = localDate(1 - days),
		end = localDate(1);
	const utc = (date: string) =>
		new Date(`${date}T00:00:00+05:30`).toISOString();
	return { start, end, query: `?from=${utc(start)}&to=${utc(end)}` };
}

let auth: Keycloak;
const redirectUri = `${location.origin}/dashboard/index.html`;
export async function signIn() {
	const { issuer, clientId } = await (await fetch("/dashboard/config")).json();
	const [url, realm] = issuer.split("/realms/");
	auth = new Keycloak({ url, realm, clientId });
	await auth.init({
		onLoad: "login-required",
		checkLoginIframe: false,
		pkceMethod: "S256",
		redirectUri,
	});
	return (
		auth.tokenParsed?.name || auth.tokenParsed?.preferred_username || "Account"
	);
}
export function signOut() {
	return auth.logout({ redirectUri });
}
export class RequestError extends Error {
	constructor(public status: number) {
		super(
			(
				{
					400: "Check the entered values.",
					401: "Session expired. Reload to sign in.",
					403: "You do not have permission for this action.",
					404: "This item is unavailable or access has changed.",
					409: "Conflict. Check for duplicate names or assigned devices.",
					503: "Service unavailable. Try again shortly.",
				} as Record<number, string>
			)[status] || "Could not complete the request.",
		);
	}
}
export async function request(
	path: string,
	method = "GET",
	body?: unknown,
	signal?: AbortSignal,
) {
	try {
		await auth.updateToken(35);
	} catch {
		throw new RequestError(401);
	}
	const result = await fetch(`/api/v1/${path}`, {
		method,
		signal,
		headers: {
			Authorization: `Bearer ${auth.token}`,
			...(body ? { "Content-Type": "application/json" } : {}),
		},
		body: body ? JSON.stringify(body) : undefined,
	});
	if (!result.ok) throw new RequestError(result.status);
	return result;
}
export async function api<T>(
	path: string,
	method = "GET",
	body?: unknown,
): Promise<T> {
	const result = await request(path, method, body);
	return result.status === 204 || result.status === 202
		? (undefined as T)
		: result.json();
}
export const estimate = (path: string, start: string, end: string) =>
	api<Estimate>(
		`${path}/bill-estimate?periodStart=${start}&periodEnd=${end}`,
	).catch((e) => {
		if (e.status === 409) return null;
		throw e;
	});

export function useLive(id: string, days: number, revision: number) {
	const [summary, setSummary] = useState<Summary>();
	const [mode, setMode] = useState("Connecting");
	const [error, setError] = useState("");
	useEffect(() => {
		const ctrl = new AbortController();
		const { signal } = ctrl;
		let attempts = 0,
			timer: number;
		const schedule = (fn: () => void, ms: number) => {
			if (!signal.aborted) timer = window.setTimeout(fn, ms);
		};
		function accept(data: Summary, source: string) {
			if (signal.aborted) return;
			setMode(source);
			setError("");
			setSummary(data);
		}
		async function poll() {
			try {
				const res = await request(
					`households/${id}/energy/summary${range(days).query}`,
					"GET",
					undefined,
					signal,
				);
				accept(await res.json(), "Polling");
			} catch (e) {
				if (signal.aborted) return;
				setMode("Disconnected");
				setError((e as Error).message);
				setSummary(undefined);
				if (e instanceof RequestError && [401, 403, 404].includes(e.status))
					return;
			}
			schedule(
				attempts >= 3 ? poll : stream,
				attempts >= 3 ? 15000 : 2000 * 2 ** attempts,
			);
		}
		async function stream() {
			try {
				const res = await request(
					`live/${id}?days=${days}`,
					"GET",
					undefined,
					signal,
				);
				if (
					!res.body ||
					!res.headers.get("content-type")?.startsWith("text/event-stream")
				)
					throw new Error();
				const reader = res.body
					.pipeThrough(new TextDecoderStream())
					.getReader();
				let buffer = "";
				while (!signal.aborted) {
					const { value, done } = await reader.read();
					if (done) break;
					buffer += value;
					const lines = buffer.split("\n");
					buffer = lines.pop() || "";
					for (const line of lines)
						if (line.startsWith("data:")) {
							accept(JSON.parse(line.slice(5)), "Live");
							attempts = 0;
						}
				}
			} catch {
				if (signal.aborted) return;
			}
			if (!signal.aborted) {
				attempts++;
				await poll();
			}
		}
		setError("");
		setMode("Connecting");
		setSummary(undefined);
		if (revision >= 0) stream();
		return () => {
			ctrl.abort();
			clearTimeout(timer);
		};
	}, [id, days, revision]);
	return { summary, mode, error };
}
