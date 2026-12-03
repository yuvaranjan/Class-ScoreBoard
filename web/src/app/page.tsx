import Link from "next/link";
import { ShieldCheck, Smartphone } from "lucide-react";

export default function HomePage() {
  return (
    <main className="mx-auto flex min-h-screen max-w-3xl flex-col justify-center px-5 py-12">
      <div className="mb-8">
        <span className="inline-block rounded-full bg-blue-500/15 px-3 py-1 text-xs font-semibold uppercase tracking-wider text-blue-300">
          ClassScoreBoard v2
        </span>
        <h1 className="mt-3 text-3xl font-extrabold tracking-tight text-white sm:text-4xl">
          Fast Classroom Score Sync
        </h1>
        <p className="mt-2 text-sm text-slate-400 sm:text-base">
          Sub-100ms Realtime score syncing between your smart board, phone PWA companion, and online admin dashboard.
        </p>
      </div>

      <div className="grid gap-4 sm:grid-cols-2">
        <Link
          href="/remote"
          className="group rounded-2xl border border-slate-800 bg-slate-900/70 p-6 transition hover:border-blue-500/60 hover:bg-slate-900"
        >
          <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-blue-600/20 text-blue-400">
            <Smartphone className="h-6 w-6" />
          </div>
          <h2 className="mt-4 text-lg font-bold text-white">Phone Companion (PWA)</h2>
          <p className="mt-1 text-sm text-slate-400">
            Pair with a 6-character Join Code, install to your home screen, and tap to score even on slow Wi-Fi.
          </p>
          <span className="mt-4 inline-block text-xs font-semibold text-blue-400 group-hover:underline">
            Open Remote →
          </span>
        </Link>

        <Link
          href="/admin"
          className="group rounded-2xl border border-slate-800 bg-slate-900/70 p-6 transition hover:border-emerald-500/60 hover:bg-slate-900"
        >
          <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-emerald-600/20 text-emerald-400">
            <ShieldCheck className="h-6 w-6" />
          </div>
          <h2 className="mt-4 text-lg font-bold text-white">Admin Dashboard</h2>
          <p className="mt-1 text-sm text-slate-400">
            Create classroom accounts, manage subjects, generate Join Codes, and monitor live classroom scores.
          </p>
          <span className="mt-4 inline-block text-xs font-semibold text-emerald-400 group-hover:underline">
            Open Admin →
          </span>
        </Link>
      </div>
    </main>
  );
}
