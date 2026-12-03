"use client";

import { Suspense, useCallback, useEffect, useRef, useState } from "react";
import { useSearchParams } from "next/navigation";
import {
  ChevronLeft,
  ChevronRight,
  Download,
  LogOut,
  RefreshCw,
  RotateCcw,
  Wifi,
  WifiOff,
} from "lucide-react";
import type { RealtimeChannel } from "@supabase/supabase-js";
import { getSupabase, sendHttpBroadcast } from "@/lib/supabase";
import type { ClassroomSnapshot, QueuedAction, Subject } from "@/lib/types";

const SNAPSHOT_KEY = "csb_v2_snapshot";
const QUEUE_KEY = "csb_v2_queue";

/**
 * Merges consecutive ADJUST actions for the same classroom/subject/team and
 * collapses consecutive SET_SUBJECT actions so 1-bar 4G sends minimal payloads.
 * Never merges across a RESET boundary for the same subject.
 */
function coalesceQueue(
  items: QueuedAction[],
  lockedId: string | null = null
): QueuedAction[] {
  const result: QueuedAction[] = [];
  for (const item of items) {
    const prev = result[result.length - 1];
    const canMergeWithPrev = prev && prev.id !== lockedId;
    if (
      canMergeWithPrev &&
      item.type === "ADJUST" &&
      prev.type === "ADJUST" &&
      prev.join_code === item.join_code &&
      prev.subject_id === item.subject_id &&
      prev.team === item.team
    ) {
      const mergedDelta = (prev.delta ?? 0) + (item.delta ?? 0);
      if (mergedDelta === 0) {
        result.pop();
      } else {
        result[result.length - 1] = { ...prev, delta: mergedDelta };
      }
      continue;
    }

    if (
      canMergeWithPrev &&
      item.type === "SET_SUBJECT" &&
      prev.type === "SET_SUBJECT" &&
      prev.join_code === item.join_code
    ) {
      result[result.length - 1] = item;
      continue;
    }

    result.push(item);
  }
  return result;
}

interface BeforeInstallPromptEvent extends Event {
  prompt: () => Promise<void>;
  userChoice: Promise<{ outcome: "accepted" | "dismissed" }>;
}

function RemoteCompanionInner() {
  const searchParams = useSearchParams();
  const [snapshot, setSnapshot] = useState<ClassroomSnapshot | null>(null);
  const [joinCodeInput, setJoinCodeInput] = useState("");
  const [pairing, setPairing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [liveStatus, setLiveStatus] = useState<"connecting" | "live" | "offline">("offline");
  const [resetArmed, setResetArmed] = useState(false);
  const [installPrompt, setInstallPrompt] = useState<BeforeInstallPromptEvent | null>(null);
  const [pendingCount, setPendingCount] = useState(0);

  const channelRef = useRef<RealtimeChannel | null>(null);
  const swipeStartRef = useRef<{ x: number; y: number } | null>(null);
  const resetTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const flushTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const retryTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const isFlushingRef = useRef(false);
  const inFlightIdRef = useRef<string | null>(null);
  const retryAttemptRef = useRef(0);
  const liveStatusRef = useRef(liveStatus);
  liveStatusRef.current = liveStatus;
  const snapshotRef = useRef<ClassroomSnapshot | null>(null);
  snapshotRef.current = snapshot;

  // Save snapshot to localStorage (update ref synchronously so rapid taps never read stale state)
  const persistSnapshot = useCallback((next: ClassroomSnapshot | null) => {
    snapshotRef.current = next;
    setSnapshot(next);
    if (typeof window === "undefined") return;
    if (next) {
      localStorage.setItem(SNAPSHOT_KEY, JSON.stringify(next));
    } else {
      localStorage.removeItem(SNAPSHOT_KEY);
    }
  }, []);

  const readQueue = useCallback((): QueuedAction[] => {
    if (typeof window === "undefined") return [];
    try {
      const raw = localStorage.getItem(QUEUE_KEY);
      return raw ? (JSON.parse(raw) as QueuedAction[]) : [];
    } catch {
      return [];
    }
  }, []);

  const writeQueue = useCallback((items: QueuedAction[]) => {
    setPendingCount(items.length);
    if (typeof window === "undefined") return;
    localStorage.setItem(QUEUE_KEY, JSON.stringify(items));
  }, []);

  const pairWithCode = useCallback(
    async (rawCode: string) => {
      const code = rawCode.trim().toUpperCase().replace(/-/g, "");
      if (!code) {
        setError("Enter a valid 6-character Join Code.");
        return;
      }
      setPairing(true);
      setError(null);
      try {
        const supabase = getSupabase();
        const { data, error: rpcErr } = await supabase.rpc("pair_classroom", {
          p_join_code: code,
        });
        if (rpcErr) throw new Error(rpcErr.message);
        persistSnapshot(data as ClassroomSnapshot);
      } catch (e) {
        setError(e instanceof Error ? e.message : "Failed to pair classroom.");
      } finally {
        setPairing(false);
      }
    },
    [persistSnapshot]
  );

  // Load cached snapshot + check ?code= query param + PWA install listener
  useEffect(() => {
    const cached = localStorage.getItem(SNAPSHOT_KEY);
    if (cached) {
      try {
        setSnapshot(JSON.parse(cached) as ClassroomSnapshot);
      } catch {
        localStorage.removeItem(SNAPSHOT_KEY);
      }
    }
    setPendingCount(readQueue().length);

    const codeParam = searchParams.get("code");
    if (codeParam) {
      setJoinCodeInput(codeParam.toUpperCase());
      pairWithCode(codeParam);
    }

    const onBeforeInstall = (e: Event) => {
      e.preventDefault();
      setInstallPrompt(e as BeforeInstallPromptEvent);
    };
    window.addEventListener("beforeinstallprompt", onBeforeInstall);
    return () => window.removeEventListener("beforeinstallprompt", onBeforeInstall);
  }, [pairWithCode, searchParams]);

  const flushQueueRef = useRef<() => Promise<void>>(async () => {});

  const scheduleRetry = useCallback((delayOverrideMs?: number) => {
    if (retryTimerRef.current) clearTimeout(retryTimerRef.current);
    const delayMs =
      delayOverrideMs ??
      Math.min(15_000, 3000 * Math.pow(2, Math.min(retryAttemptRef.current, 3)));
    if (delayOverrideMs === undefined) {
      retryAttemptRef.current += 1;
    }
    retryTimerRef.current = setTimeout(() => {
      retryTimerRef.current = null;
      void flushQueueRef.current();
    }, delayMs);
  }, []);

  const flushQueue = useCallback(async () => {
    if (isFlushingRef.current) return;
    const coalesced = coalesceQueue(readQueue());
    if (coalesced.length === 0) {
      writeQueue([]);
      return;
    }

    isFlushingRef.current = true;
    writeQueue(coalesced);

    const supabase = getSupabase();
    let flushedAny = false;
    let failed = false;

    try {
      for (const item of coalesced) {
        inFlightIdRef.current = item.id;
        try {
          if (item.type === "ADJUST" && item.team && item.delta !== undefined) {
            const { error: err } = await supabase.rpc("adjust_score", {
              p_join_code: item.join_code,
              p_subject_id: item.subject_id,
              p_team: item.team,
              p_delta: item.delta,
              p_source: "companion",
            });
            if (err) throw err;
          } else if (item.type === "RESET") {
            const { error: err } = await supabase.rpc("reset_subject_scores", {
              p_join_code: item.join_code,
              p_subject_id: item.subject_id,
              p_source: "companion",
            });
            if (err) throw err;
          } else if (item.type === "SET_SUBJECT") {
            const { error: err } = await supabase.rpc("set_active_subject", {
              p_join_code: item.join_code,
              p_subject_id: item.subject_id,
            });
            if (err) throw err;
          }

          flushedAny = true;
          // Remove only the succeeded item so any taps made while in-flight are preserved
          const current = readQueue();
          writeQueue(current.filter((q) => q.id !== item.id));
        } catch {
          failed = true;
          break;
        } finally {
          inFlightIdRef.current = null;
        }
      }
    } finally {
      inFlightIdRef.current = null;
      isFlushingRef.current = false;
    }

    const remaining = readQueue();
    if (remaining.length === 0) {
      retryAttemptRef.current = 0;
      if (retryTimerRef.current) {
        clearTimeout(retryTimerRef.current);
        retryTimerRef.current = null;
      }

      if (flushedAny && snapshotRef.current) {
        const cur = snapshotRef.current;
        if (liveStatusRef.current === "live" && channelRef.current) {
          void channelRef.current.send({
            type: "broadcast",
            event: "classroom_refresh",
            payload: {},
          });
        } else {
          void sendHttpBroadcast(cur.classroom_id, "classroom_refresh", {});
        }

        // Authoritative reconcile after flush so phone matches Postgres/Android
        const { data } = await supabase.rpc("get_classroom_state", {
          p_join_code: cur.join_code,
        });
        if (data && readQueue().length === 0) {
          persistSnapshot(data as ClassroomSnapshot);
        }
      }
    } else if (failed) {
      scheduleRetry();
    } else {
      // New items arrived while we were flushing; coalesce and send right away
      scheduleRetry(350);
    }
  }, [persistSnapshot, readQueue, scheduleRetry, writeQueue]);

  flushQueueRef.current = flushQueue;

  const enqueueAction = useCallback(
    (action: QueuedAction, delayMs: number) => {
      const next = coalesceQueue([...readQueue(), action], inFlightIdRef.current);
      writeQueue(next);
      if (flushTimerRef.current) clearTimeout(flushTimerRef.current);
      flushTimerRef.current = setTimeout(() => {
        flushTimerRef.current = null;
        void flushQueue();
      }, delayMs);
    },
    [flushQueue, readQueue, writeQueue]
  );

  const reconcileState = useCallback(
    async (code: string) => {
      await flushQueue();
      if (readQueue().length > 0) return;

      const supabase = getSupabase();
      const { data } = await supabase.rpc("get_classroom_state", {
        p_join_code: code,
      });
      if (data && readQueue().length === 0) {
        persistSnapshot(data as ClassroomSnapshot);
      }
    },
    [flushQueue, persistSnapshot, readQueue]
  );

  // Realtime Broadcast subscription
  useEffect(() => {
    if (!snapshot?.classroom_id) return;
    const supabase = getSupabase();
    setLiveStatus("connecting");

    const channel = supabase.channel(`classroom:${snapshot.classroom_id}`, {
      config: {
        broadcast: { self: false, ack: false },
      },
    });

    channel
      .on("broadcast", { event: "score_update" }, ({ payload }) => {
        const cur = snapshotRef.current;
        if (!cur) return;
        const { subject_id, score_a, score_b, team, delta, reset } = payload as {
          subject_id: string;
          score_a?: number;
          score_b?: number;
          team?: "A" | "B";
          delta?: number;
          reset?: boolean;
        };
        persistSnapshot({
          ...cur,
          subjects: cur.subjects.map((s) => {
            if (s.id !== subject_id) return s;
            if (reset) return { ...s, score_a: 0, score_b: 0 };
            if (team === "A" && typeof delta === "number") {
              return { ...s, score_a: Math.max(0, s.score_a + delta) };
            }
            if (team === "B" && typeof delta === "number") {
              return { ...s, score_b: Math.max(0, s.score_b + delta) };
            }
            return {
              ...s,
              score_a: typeof score_a === "number" ? score_a : s.score_a,
              score_b: typeof score_b === "number" ? score_b : s.score_b,
            };
          }),
        });
      })
      .on("broadcast", { event: "subject_change" }, ({ payload }) => {
        const cur = snapshotRef.current;
        if (!cur) return;
        const { subject_id } = payload as { subject_id: string };
        if (cur.subjects.some((s) => s.id === subject_id)) {
          persistSnapshot({ ...cur, active_subject_id: subject_id });
        } else {
          reconcileState(cur.join_code);
        }
      })
      .on("broadcast", { event: "classroom_refresh" }, () => {
        const cur = snapshotRef.current;
        if (cur) reconcileState(cur.join_code);
      })
      .subscribe((status) => {
        if (status === "SUBSCRIBED") {
          setLiveStatus("live");
          reconcileState(snapshot.join_code);
        } else if (status === "CHANNEL_ERROR" || status === "TIMED_OUT" || status === "CLOSED") {
          setLiveStatus("offline");
        }
      });

    channelRef.current = channel;

    const onOnline = () => {
      const cur = snapshotRef.current;
      if (cur) void reconcileState(cur.join_code);
    };
    const onWake = () => {
      if (document.visibilityState && document.visibilityState !== "visible") return;
      const cur = snapshotRef.current;
      if (!cur) return;
      if (readQueue().length > 0) {
        void flushQueue();
      } else if (liveStatusRef.current === "live") {
        void reconcileState(cur.join_code);
      }
    };
    window.addEventListener("online", onOnline);
    document.addEventListener("visibilitychange", onWake);
    window.addEventListener("pageshow", onWake);

    return () => {
      window.removeEventListener("online", onOnline);
      document.removeEventListener("visibilitychange", onWake);
      window.removeEventListener("pageshow", onWake);
      if (flushTimerRef.current) clearTimeout(flushTimerRef.current);
      if (retryTimerRef.current) clearTimeout(retryTimerRef.current);
      supabase.removeChannel(channel);
      channelRef.current = null;
    };
  }, [snapshot?.classroom_id, snapshot?.join_code, flushQueue, persistSnapshot, readQueue, reconcileState]);

  const activeIndex = snapshot
    ? Math.max(
        0,
        snapshot.subjects.findIndex((s) => s.id === snapshot.active_subject_id)
      )
    : 0;
  const activeSubject: Subject | null = snapshot?.subjects[activeIndex] ?? null;

  const adjustScore = (team: "A" | "B", delta: number) => {
    const cur = snapshotRef.current;
    if (!cur) return;
    const curSubject =
      cur.subjects.find((s) => s.id === cur.active_subject_id) ?? cur.subjects[0];
    if (!curSubject) return;

    const nextA =
      team === "A" ? Math.max(0, curSubject.score_a + delta) : curSubject.score_a;
    const nextB =
      team === "B" ? Math.max(0, curSubject.score_b + delta) : curSubject.score_b;

    // 0ms optimistic UI
    persistSnapshot({
      ...cur,
      subjects: cur.subjects.map((s) =>
        s.id === curSubject.id ? { ...s, score_a: nextA, score_b: nextB } : s
      ),
    });

    // Sub-100ms non-clobbering Realtime Broadcast
    if (liveStatusRef.current === "live") {
      void channelRef.current?.send({
        type: "broadcast",
        event: "score_update",
        payload: {
          subject_id: curSubject.id,
          team,
          delta,
          score_a: nextA,
          score_b: nextB,
        },
      });
    }

    // Coalesced single-flight outbox (prevents rubber-banding & batches rapid taps)
    enqueueAction(
      {
        id: crypto.randomUUID(),
        join_code: cur.join_code,
        subject_id: curSubject.id,
        type: "ADJUST",
        team,
        delta,
      },
      350
    );
  };

  const handleReset = () => {
    const cur = snapshotRef.current;
    if (!cur) return;
    const curSubject =
      cur.subjects.find((s) => s.id === cur.active_subject_id) ?? cur.subjects[0];
    if (!curSubject) return;

    if (!resetArmed) {
      setResetArmed(true);
      if (resetTimerRef.current) clearTimeout(resetTimerRef.current);
      resetTimerRef.current = setTimeout(() => setResetArmed(false), 3000);
      return;
    }

    setResetArmed(false);
    if (resetTimerRef.current) clearTimeout(resetTimerRef.current);

    persistSnapshot({
      ...cur,
      subjects: cur.subjects.map((s) =>
        s.id === curSubject.id ? { ...s, score_a: 0, score_b: 0 } : s
      ),
    });

    if (liveStatusRef.current === "live") {
      void channelRef.current?.send({
        type: "broadcast",
        event: "score_update",
        payload: { subject_id: curSubject.id, score_a: 0, score_b: 0, reset: true },
      });
    }

    enqueueAction(
      {
        id: crypto.randomUUID(),
        join_code: cur.join_code,
        subject_id: curSubject.id,
        type: "RESET",
      },
      0
    );
  };

  const switchSubjectByOffset = (offset: number) => {
    const cur = snapshotRef.current;
    if (!cur || cur.subjects.length <= 1) return;
    const len = cur.subjects.length;
    const curIdx = Math.max(
      0,
      cur.subjects.findIndex((s) => s.id === cur.active_subject_id)
    );
    const nextIdx = ((curIdx + offset) % len + len) % len;
    const nextSubj = cur.subjects[nextIdx];

    persistSnapshot({ ...cur, active_subject_id: nextSubj.id });

    if (liveStatusRef.current === "live") {
      void channelRef.current?.send({
        type: "broadcast",
        event: "subject_change",
        payload: { subject_id: nextSubj.id },
      });
    }

    enqueueAction(
      {
        id: crypto.randomUUID(),
        join_code: cur.join_code,
        subject_id: nextSubj.id,
        type: "SET_SUBJECT",
      },
      0
    );
  };

  if (!snapshot) {
    return (
      <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center px-5 py-10">
        <div className="rounded-3xl border border-slate-800 bg-slate-900/80 p-6 shadow-xl">
          <h1 className="text-2xl font-extrabold text-white">ClassScoreBoard Remote</h1>
          <p className="mt-1 text-sm text-slate-400">
            Enter your classroom Join Code to sync directly with the smart board.
          </p>

          <form
            className="mt-6 space-y-4"
            onSubmit={(e) => {
              e.preventDefault();
              pairWithCode(joinCodeInput);
            }}
          >
            <input
              type="text"
              value={joinCodeInput}
              onChange={(e) => setJoinCodeInput(e.target.value.toUpperCase())}
              placeholder="e.g. K7M4P2"
              maxLength={8}
              className="w-full rounded-2xl border border-slate-700 bg-slate-950 px-4 py-4 text-center text-2xl font-bold tracking-[0.25em] text-white uppercase outline-none focus:border-blue-500"
            />
            {error && <p className="text-sm text-red-400">{error}</p>}
            <button
              type="submit"
              disabled={pairing}
              className="w-full rounded-2xl bg-blue-600 py-4 text-base font-bold text-white transition active:scale-[0.98] disabled:opacity-50"
            >
              {pairing ? "Pairing..." : "Pair Classroom"}
            </button>
          </form>

          {installPrompt && (
            <button
              type="button"
              onClick={async () => {
                await installPrompt.prompt();
                setInstallPrompt(null);
              }}
              className="mt-4 flex w-full items-center justify-center gap-2 rounded-2xl border border-slate-700 py-3 text-sm font-semibold text-slate-200"
            >
              <Download className="h-4 w-4" />
              Install App (Offline-Ready)
            </button>
          )}
        </div>
      </main>
    );
  }

  return (
    <main className="mx-auto flex min-h-screen max-w-md flex-col justify-between px-4 py-4 select-none">
      {/* Top Header */}
      <header className="flex items-center justify-between rounded-2xl border border-slate-800 bg-slate-900/80 px-4 py-3">
        <div>
          <h1 className="text-base font-bold text-white">{snapshot.name}</h1>
          <div className="flex items-center gap-2 text-xs text-slate-400">
            <span className="font-mono font-semibold text-blue-300">{snapshot.join_code}</span>
            <span>•</span>
            <span className="flex items-center gap-1">
              {liveStatus === "live" ? (
                <>
                  <Wifi className="h-3.5 w-3.5 text-emerald-400" />
                  <span className="text-emerald-400">Live</span>
                </>
              ) : (
                <>
                  <WifiOff className="h-3.5 w-3.5 text-amber-400" />
                  <span className="text-amber-400">
                    {liveStatus === "connecting" ? "Connecting" : "Offline"}
                  </span>
                </>
              )}
            </span>
            {pendingCount > 0 && (
              <span className="rounded-full bg-amber-500/20 px-2 py-0.5 text-[11px] font-semibold text-amber-300">
                Queued ({pendingCount})
              </span>
            )}
          </div>
        </div>

        <div className="flex items-center gap-1">
          {installPrompt && (
            <button
              type="button"
              onClick={async () => {
                await installPrompt.prompt();
                setInstallPrompt(null);
              }}
              className="rounded-xl p-2 text-blue-400 hover:bg-slate-800"
              title="Install PWA"
            >
              <Download className="h-4 w-4" />
            </button>
          )}
          <button
            type="button"
            onClick={() => reconcileState(snapshot.join_code)}
            className="rounded-xl p-2 text-slate-300 hover:bg-slate-800"
            title="Refresh"
          >
            <RefreshCw className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={() => {
              persistSnapshot(null);
              writeQueue([]);
              setJoinCodeInput("");
            }}
            className="rounded-xl p-2 text-red-400 hover:bg-slate-800"
            title="Unpair"
          >
            <LogOut className="h-4 w-4" />
          </button>
        </div>
      </header>

      {/* Swipeable Subject Switcher */}
      <section
        className="my-3 flex items-center justify-between rounded-2xl border border-slate-700/80 bg-slate-900 px-2 py-2"
        onTouchStart={(e) => {
          swipeStartRef.current = {
            x: e.touches[0].clientX,
            y: e.touches[0].clientY,
          };
        }}
        onTouchEnd={(e) => {
          if (!swipeStartRef.current) return;
          const dx = e.changedTouches[0].clientX - swipeStartRef.current.x;
          const dy = e.changedTouches[0].clientY - swipeStartRef.current.y;
          swipeStartRef.current = null;
          if (Math.abs(dx) > 40 && Math.abs(dx) > Math.abs(dy)) {
            switchSubjectByOffset(dx < 0 ? 1 : -1);
          }
        }}
      >
        <button
          type="button"
          onClick={() => switchSubjectByOffset(-1)}
          className="flex h-11 w-11 items-center justify-center rounded-xl bg-slate-800 text-slate-200 active:scale-95"
          aria-label="Previous subject"
        >
          <ChevronLeft className="h-5 w-5" />
        </button>

        <div className="text-center">
          <div className="text-xs font-medium uppercase tracking-wider text-slate-400">
            Subject ({activeIndex + 1}/{snapshot.subjects.length}) • Swipe
          </div>
          <div className="text-lg font-extrabold uppercase tracking-wide text-white">
            {activeSubject?.name ?? "General"}
          </div>
        </div>

        <button
          type="button"
          onClick={() => switchSubjectByOffset(1)}
          className="flex h-11 w-11 items-center justify-center rounded-xl bg-slate-800 text-slate-200 active:scale-95"
          aria-label="Next subject"
        >
          <ChevronRight className="h-5 w-5" />
        </button>
      </section>

      {/* Big +1 Tap Zones */}
      <section className="grid flex-1 grid-cols-2 gap-3">
        <button
          type="button"
          onClick={() => adjustScore("A", 1)}
          className="flex flex-col items-center justify-center rounded-3xl bg-blue-800 p-4 text-white shadow-lg transition active:scale-[0.97] active:bg-blue-700"
        >
          <span className="text-xs font-bold uppercase tracking-widest text-blue-200">
            {snapshot.team_a_name}
          </span>
          <span className="mt-2 text-7xl font-black tabular-nums">
            {String(activeSubject?.score_a ?? 0).padStart(2, "0")}
          </span>
          <span className="mt-4 rounded-full bg-white/15 px-4 py-1 text-sm font-bold">
            +1 TAP
          </span>
        </button>

        <button
          type="button"
          onClick={() => adjustScore("B", 1)}
          className="flex flex-col items-center justify-center rounded-3xl bg-red-800 p-4 text-white shadow-lg transition active:scale-[0.97] active:bg-red-700"
        >
          <span className="text-xs font-bold uppercase tracking-widest text-red-200">
            {snapshot.team_b_name}
          </span>
          <span className="mt-2 text-7xl font-black tabular-nums">
            {String(activeSubject?.score_b ?? 0).padStart(2, "0")}
          </span>
          <span className="mt-4 rounded-full bg-white/15 px-4 py-1 text-sm font-bold">
            +1 TAP
          </span>
        </button>
      </section>

      {/* Bottom Controls (-1 & Reset) */}
      <footer className="mt-3 grid grid-cols-3 gap-3">
        <button
          type="button"
          onClick={() => adjustScore("A", -1)}
          className="rounded-2xl border border-slate-800 bg-slate-900 py-4 text-base font-bold text-blue-300 active:scale-95"
        >
          -1 {snapshot.team_a_name}
        </button>
        <button
          type="button"
          onClick={handleReset}
          className={`flex items-center justify-center gap-1.5 rounded-2xl py-4 text-base font-bold transition active:scale-95 ${
            resetArmed
              ? "bg-red-600 text-white"
              : "border border-slate-800 bg-slate-900 text-slate-200"
          }`}
        >
          <RotateCcw className="h-4 w-4" />
          {resetArmed ? "Confirm?" : "Reset"}
        </button>
        <button
          type="button"
          onClick={() => adjustScore("B", -1)}
          className="rounded-2xl border border-slate-800 bg-slate-900 py-4 text-base font-bold text-red-300 active:scale-95"
        >
          -1 {snapshot.team_b_name}
        </button>
      </footer>
    </main>
  );
}

export default function RemotePage() {
  return (
    <Suspense
      fallback={
        <main className="flex min-h-screen items-center justify-center text-slate-400">
          Loading remote...
        </main>
      }
    >
      <RemoteCompanionInner />
    </Suspense>
  );
}
