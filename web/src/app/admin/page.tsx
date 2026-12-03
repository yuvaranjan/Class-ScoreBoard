"use client";

import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import {
  Check,
  Copy,
  ExternalLink,
  LogOut,
  Plus,
  RefreshCw,
  RotateCw,
  Trash2,
} from "lucide-react";
import type { User } from "@supabase/supabase-js";
import { getSupabase } from "@/lib/supabase";
import type { AdminClassroomRow, Subject } from "@/lib/types";

export default function AdminPage() {
  const [user, setUser] = useState<User | null>(null);
  const [isAdmin, setIsAdmin] = useState<boolean | null>(null);
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [authError, setAuthError] = useState<string | null>(null);
  const [authLoading, setAuthLoading] = useState(false);

  const [classrooms, setClassrooms] = useState<AdminClassroomRow[]>([]);
  const [loadingData, setLoadingData] = useState(false);
  const [copiedId, setCopiedId] = useState<string | null>(null);

  // Create classroom form
  const [newName, setNewName] = useState("");
  const [newTeamA, setNewTeamA] = useState("TEAM A");
  const [newTeamB, setNewTeamB] = useState("TEAM B");
  const [newSubjectsText, setNewSubjectsText] = useState("Math, Science, English");
  const [creating, setCreating] = useState(false);
  const [newSubjectInputs, setNewSubjectInputs] = useState<Record<string, string>>({});

  const loadClassrooms = useCallback(async () => {
    setLoadingData(true);
    const supabase = getSupabase();
    const { data, error } = await supabase
      .from("classrooms")
      .select(
        "id, name, team_a_name, team_b_name, join_code, active_subject_id, created_at, subjects(id, name, score_a, score_b, sort_order)"
      )
      .order("created_at", { ascending: false });

    if (!error && data) {
      const normalized = (data as AdminClassroomRow[]).map((c) => ({
        ...c,
        subjects: [...(c.subjects ?? [])].sort((a, b) => a.sort_order - b.sort_order),
      }));
      setClassrooms(normalized);
    }
    setLoadingData(false);
  }, []);

  const checkAdminAndLoad = useCallback(
    async (currentUser: User | null) => {
      setUser(currentUser);
      if (!currentUser) {
        setIsAdmin(null);
        setClassrooms([]);
        return;
      }
      const supabase = getSupabase();
      const { data } = await supabase
        .from("admins")
        .select("user_id")
        .eq("user_id", currentUser.id)
        .maybeSingle();

      const adminOk = Boolean(data?.user_id);
      setIsAdmin(adminOk);
      if (adminOk) {
        await loadClassrooms();
      }
    },
    [loadClassrooms]
  );

  useEffect(() => {
    const supabase = getSupabase();
    supabase.auth.getUser().then(({ data }) => {
      checkAdminAndLoad(data.user ?? null);
    });
    const {
      data: { subscription },
    } = supabase.auth.onAuthStateChange((_event, session) => {
      checkAdminAndLoad(session?.user ?? null);
    });
    return () => subscription.unsubscribe();
  }, [checkAdminAndLoad]);

  const handleSignIn = async (e: React.FormEvent) => {
    e.preventDefault();
    setAuthLoading(true);
    setAuthError(null);
    const supabase = getSupabase();
    const { error } = await supabase.auth.signInWithPassword({ email, password });
    if (error) {
      setAuthError(error.message);
    }
    setAuthLoading(false);
  };

  const handleCreateClassroom = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newName.trim()) return;
    setCreating(true);
    const subjects = newSubjectsText
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);

    const supabase = getSupabase();
    const { error } = await supabase.rpc("admin_create_classroom", {
      p_name: newName.trim(),
      p_team_a: newTeamA.trim() || "TEAM A",
      p_team_b: newTeamB.trim() || "TEAM B",
      p_subjects: subjects.length > 0 ? subjects : ["General"],
    });
    setCreating(false);
    if (!error) {
      setNewName("");
      await loadClassrooms();
    }
  };

  const handleAddSubject = async (classroom: AdminClassroomRow) => {
    const name = (newSubjectInputs[classroom.id] ?? "").trim();
    if (!name) return;
    const nextOrder =
      classroom.subjects.length > 0
        ? Math.max(...classroom.subjects.map((s) => s.sort_order)) + 1
        : 0;

    const supabase = getSupabase();
    await supabase.from("subjects").insert({
      classroom_id: classroom.id,
      name,
      sort_order: nextOrder,
    });
    setNewSubjectInputs((prev) => ({ ...prev, [classroom.id]: "" }));
    await loadClassrooms();
  };

  const handleDeleteSubject = async (classroomId: string, subject: Subject, totalCount: number) => {
    if (totalCount <= 1) return;
    const supabase = getSupabase();
    await supabase.from("subjects").delete().eq("id", subject.id);
    await loadClassrooms();
  };

  const handleRotateCode = async (classroomId: string) => {
    const supabase = getSupabase();
    await supabase.rpc("admin_rotate_join_code", { p_classroom_id: classroomId });
    await loadClassrooms();
  };

  const handleDeleteClassroom = async (classroomId: string) => {
    const supabase = getSupabase();
    await supabase.from("classrooms").delete().eq("id", classroomId);
    await loadClassrooms();
  };

  const copyText = async (key: string, text: string) => {
    await navigator.clipboard.writeText(text);
    setCopiedId(key);
    setTimeout(() => setCopiedId(null), 1800);
  };

  if (!user) {
    return (
      <main className="mx-auto flex min-h-screen max-w-md flex-col justify-center px-5 py-10">
        <div className="rounded-3xl border border-slate-800 bg-slate-900/80 p-6 shadow-xl">
          <h1 className="text-2xl font-extrabold text-white">Admin Sign In</h1>
          <p className="mt-1 text-sm text-slate-400">
            Only authorized admins can create classroom accounts and generate Join Codes.
          </p>
          <form onSubmit={handleSignIn} className="mt-6 space-y-4">
            <input
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
              placeholder="Admin email"
              className="w-full rounded-xl border border-slate-700 bg-slate-950 px-4 py-3 text-sm text-white outline-none focus:border-blue-500"
            />
            <input
              type="password"
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="Password"
              className="w-full rounded-xl border border-slate-700 bg-slate-950 px-4 py-3 text-sm text-white outline-none focus:border-blue-500"
            />
            {authError && <p className="text-sm text-red-400">{authError}</p>}
            <button
              type="submit"
              disabled={authLoading}
              className="w-full rounded-xl bg-emerald-600 py-3 text-sm font-bold text-white transition hover:bg-emerald-500 disabled:opacity-50"
            >
              {authLoading ? "Signing in..." : "Sign In"}
            </button>
          </form>
        </div>
      </main>
    );
  }

  if (isAdmin === false) {
    return (
      <main className="mx-auto flex min-h-screen max-w-lg flex-col justify-center px-5 py-10">
        <div className="rounded-3xl border border-amber-800/60 bg-slate-900 p-6">
          <h1 className="text-xl font-bold text-amber-300">Admin Access Required</h1>
          <p className="mt-2 text-sm text-slate-300">
            Signed in as <span className="font-semibold">{user.email}</span>, but this user is not in{" "}
            <code className="text-amber-200">public.admins</code>.
          </p>
          <pre className="mt-4 overflow-x-auto rounded-xl bg-slate-950 p-3 text-xs text-slate-300">
            {`insert into public.admins (user_id, email)\nvalues ('${user.id}', '${user.email ?? ""}');`}
          </pre>
          <button
            type="button"
            onClick={() => getSupabase().auth.signOut()}
            className="mt-4 rounded-xl border border-slate-700 px-4 py-2 text-sm font-semibold text-slate-200"
          >
            Sign Out
          </button>
        </div>
      </main>
    );
  }

  return (
    <main className="mx-auto max-w-5xl px-5 py-8">
      <header className="flex flex-wrap items-center justify-between gap-4 border-b border-slate-800 pb-5">
        <div>
          <h1 className="text-2xl font-extrabold text-white">ClassScoreBoard Admin</h1>
          <p className="text-sm text-slate-400">{user.email}</p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={loadClassrooms}
            className="flex items-center gap-1.5 rounded-xl border border-slate-700 px-3 py-2 text-xs font-semibold text-slate-200 hover:bg-slate-800"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loadingData ? "animate-spin" : ""}`} />
            Refresh
          </button>
          <button
            type="button"
            onClick={() => getSupabase().auth.signOut()}
            className="flex items-center gap-1.5 rounded-xl border border-slate-700 px-3 py-2 text-xs font-semibold text-red-300 hover:bg-slate-800"
          >
            <LogOut className="h-3.5 w-3.5" />
            Sign Out
          </button>
        </div>
      </header>

      {/* Create Classroom Form */}
      <section className="mt-6 rounded-2xl border border-slate-800 bg-slate-900/70 p-5">
        <h2 className="text-base font-bold text-white">Create New Classroom Account</h2>
        <form onSubmit={handleCreateClassroom} className="mt-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <input
            type="text"
            required
            value={newName}
            onChange={(e) => setNewName(e.target.value)}
            placeholder="Classroom (e.g. CSE-A)"
            className="rounded-xl border border-slate-700 bg-slate-950 px-3 py-2.5 text-sm text-white outline-none focus:border-blue-500"
          />
          <input
            type="text"
            value={newTeamA}
            onChange={(e) => setNewTeamA(e.target.value)}
            placeholder="Team A"
            className="rounded-xl border border-slate-700 bg-slate-950 px-3 py-2.5 text-sm text-white outline-none focus:border-blue-500"
          />
          <input
            type="text"
            value={newTeamB}
            onChange={(e) => setNewTeamB(e.target.value)}
            placeholder="Team B"
            className="rounded-xl border border-slate-700 bg-slate-950 px-3 py-2.5 text-sm text-white outline-none focus:border-blue-500"
          />
          <input
            type="text"
            value={newSubjectsText}
            onChange={(e) => setNewSubjectsText(e.target.value)}
            placeholder="Subjects (comma-separated)"
            className="rounded-xl border border-slate-700 bg-slate-950 px-3 py-2.5 text-sm text-white outline-none focus:border-blue-500"
          />
          <button
            type="submit"
            disabled={creating}
            className="flex items-center justify-center gap-2 rounded-xl bg-blue-600 px-4 py-2.5 text-sm font-bold text-white hover:bg-blue-500 disabled:opacity-50 sm:col-span-2 lg:col-span-4"
          >
            <Plus className="h-4 w-4" />
            {creating ? "Creating..." : "Create Classroom & Generate Join Code"}
          </button>
        </form>
      </section>

      {/* Classrooms List */}
      <section className="mt-6 grid gap-4 md:grid-cols-2">
        {classrooms.map((c) => {
          const totalA = c.subjects.reduce((acc, s) => acc + s.score_a, 0);
          const totalB = c.subjects.reduce((acc, s) => acc + s.score_b, 0);
          const remoteUrl =
            typeof window !== "undefined"
              ? `${window.location.origin}/remote?code=${c.join_code}`
              : `/remote?code=${c.join_code}`;

          return (
            <div
              key={c.id}
              className="flex flex-col justify-between rounded-2xl border border-slate-800 bg-slate-900/70 p-5"
            >
              <div>
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <h3 className="text-lg font-bold text-white">{c.name}</h3>
                    <p className="text-xs text-slate-400">
                      {c.team_a_name} ({totalA}) vs {c.team_b_name} ({totalB})
                    </p>
                  </div>

                  <div className="flex items-center gap-1">
                    <Link
                      href={`/classroom/${c.id}`}
                      className="rounded-lg border border-slate-700 p-2 text-slate-300 hover:bg-slate-800"
                      title="Open Live Board"
                    >
                      <ExternalLink className="h-4 w-4" />
                    </Link>
                    <button
                      type="button"
                      onClick={() => handleDeleteClassroom(c.id)}
                      className="rounded-lg border border-slate-700 p-2 text-red-400 hover:bg-slate-800"
                      title="Delete Classroom"
                    >
                      <Trash2 className="h-4 w-4" />
                    </button>
                  </div>
                </div>

                {/* Join Code Bar */}
                <div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-xl bg-slate-950 px-3 py-2.5">
                  <div>
                    <span className="text-[11px] uppercase tracking-wider text-slate-400">
                      Join Code
                    </span>
                    <div className="font-mono text-lg font-extrabold tracking-widest text-blue-300">
                      {c.join_code}
                    </div>
                  </div>
                  <div className="flex items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => copyText(`code-${c.id}`, c.join_code)}
                      className="flex items-center gap-1 rounded-lg bg-slate-800 px-2.5 py-1.5 text-xs font-semibold text-slate-200"
                    >
                      {copiedId === `code-${c.id}` ? (
                        <Check className="h-3.5 w-3.5 text-emerald-400" />
                      ) : (
                        <Copy className="h-3.5 w-3.5" />
                      )}
                      Code
                    </button>
                    <button
                      type="button"
                      onClick={() => copyText(`link-${c.id}`, remoteUrl)}
                      className="flex items-center gap-1 rounded-lg bg-slate-800 px-2.5 py-1.5 text-xs font-semibold text-slate-200"
                    >
                      {copiedId === `link-${c.id}` ? (
                        <Check className="h-3.5 w-3.5 text-emerald-400" />
                      ) : (
                        <Copy className="h-3.5 w-3.5" />
                      )}
                      Remote Link
                    </button>
                    <button
                      type="button"
                      onClick={() => handleRotateCode(c.id)}
                      className="rounded-lg bg-slate-800 p-1.5 text-amber-300"
                      title="Rotate Join Code"
                    >
                      <RotateCw className="h-3.5 w-3.5" />
                    </button>
                  </div>
                </div>

                {/* Subjects */}
                <div className="mt-4 space-y-1.5">
                  {c.subjects.map((s) => (
                    <div
                      key={s.id}
                      className="flex items-center justify-between rounded-lg bg-slate-800/60 px-3 py-1.5 text-sm"
                    >
                      <span className="font-medium text-slate-200">
                        {s.name}
                        {c.active_subject_id === s.id && (
                          <span className="ml-2 rounded bg-blue-500/20 px-1.5 py-0.5 text-[10px] font-bold text-blue-300">
                            ACTIVE
                          </span>
                        )}
                      </span>
                      <div className="flex items-center gap-3">
                        <span className="font-mono text-xs font-bold">
                          <span className="text-blue-300">{s.score_a}</span>
                          <span className="mx-1 text-slate-500">-</span>
                          <span className="text-red-300">{s.score_b}</span>
                        </span>
                        {c.subjects.length > 1 && (
                          <button
                            type="button"
                            onClick={() => handleDeleteSubject(c.id, s, c.subjects.length)}
                            className="text-slate-500 hover:text-red-400"
                            title="Delete Subject"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        )}
                      </div>
                    </div>
                  ))}
                </div>
              </div>

              {/* Add Subject */}
              <div className="mt-4 flex gap-2">
                <input
                  type="text"
                  value={newSubjectInputs[c.id] ?? ""}
                  onChange={(e) =>
                    setNewSubjectInputs((prev) => ({ ...prev, [c.id]: e.target.value }))
                  }
                  placeholder="Add subject..."
                  className="flex-1 rounded-xl border border-slate-700 bg-slate-950 px-3 py-2 text-xs text-white outline-none focus:border-blue-500"
                />
                <button
                  type="button"
                  onClick={() => handleAddSubject(c)}
                  className="rounded-xl bg-slate-800 px-3 py-2 text-xs font-semibold text-white hover:bg-slate-700"
                >
                  Add
                </button>
              </div>
            </div>
          );
        })}
      </section>
    </main>
  );
}
