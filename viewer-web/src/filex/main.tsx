/**
 * filex document viewer host. Loads one file that filex serves at ?src=…, then shows it with
 * Paperwren's own viewer screen (slides, Word, spreadsheets, ODF, RTF, legacy Office), coloured
 * like filex. Back, close, share and open-with are handed to filex through window.filexHost.
 */
import "@/lib/compat";
import "@/styles/global.css";
import { requestForBytes } from "@/lib/backend";
import { isLargeFile } from "@/lib/formats";
import type { OpenRequest } from "@/lib/types";
import ViewerScreen from "@/screens/viewer/ViewerScreen";
import { NavigationProvider } from "@/state/navigation";
import { RecentsProvider } from "@/state/recents";
import { SettingsProvider } from "@/state/settings";
import { LeaveHost, OpeningView, ToastHost } from "@/ui";
import { ErrorBoundary } from "@/ui/ErrorBoundary";
import { StrictMode, useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { applyFilexTheme } from "./theme";

declare global {
	interface Window {
		filexHost?: {
			close(): void;
			share(): void;
			openWith(): void;
			failed(message: string): void;
			printPage?(jobName: string): boolean;
			immersive?(on: boolean): void;
		};
	}
}

const params = new URLSearchParams(window.location.search);
const name = params.get("name") || "document";
const src = params.get("src") || "";
applyFilexTheme(params);
document.documentElement.classList.add("touch");

function Host() {
	const [request, setRequest] = useState<OpenRequest | null>(null);
	const [error, setError] = useState<string | null>(null);
	useEffect(() => {
		let gone = false;
		// Only this app's own document path: same-origin, no scheme, no "//", no "..".
		if (!/^\/doc\/[^?#]*$/.test(src) || src.includes("//") || src.includes("..")) {
			const msg = "Couldn't read the file";
			setError(msg);
			window.filexHost?.failed(msg);
			return;
		}
		fetch(src)
			.then((r) => {
				if (!r.ok) throw new Error(`Couldn't read the file (${r.status})`);
				const len = Number(r.headers.get("Content-Length"));
				if (len > 0 && isLargeFile(name, len))
					throw new Error("This file is too large to open here");
				return r.arrayBuffer();
			})
			.then((buf) => {
				if (!gone) setRequest(requestForBytes(name, new Uint8Array(buf)));
			})
			.catch((e: unknown) => {
				const msg = e instanceof Error ? e.message : String(e);
				if (!gone) setError(msg);
				window.filexHost?.failed(msg);
			});
		return () => {
			gone = true;
		};
	}, []);
	const close = () => window.filexHost?.close();
	if (error) return <div className="filex-msg">{error}</div>;
	if (!request) return <OpeningView name={name} />;
	return (
		<ViewerScreen
			request={request}
			active
			onClose={close}
			onLocate={() => {}}
			onReplace={setRequest}
			onOpen={setRequest}
		/>
	);
}

const root = document.getElementById("root");
if (root)
	createRoot(root).render(
		<StrictMode>
			<ErrorBoundary>
				<SettingsProvider>
					<RecentsProvider>
						<NavigationProvider>
							<Host />
							<LeaveHost />
							<ToastHost />
						</NavigationProvider>
					</RecentsProvider>
				</SettingsProvider>
			</ErrorBoundary>
		</StrictMode>,
	);
