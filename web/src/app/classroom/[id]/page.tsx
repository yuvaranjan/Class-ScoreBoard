"use client";

import { use, useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { ArrowLeft, Wifi } from "lucide-react";
import { getSupabase } from "@/lib/supabase";
import type { AdminClassroomRow } from "@/lib/types";

export default function ClassroomLivePage({
  params,
}: {
  params: Promise<{ id: string }>;
}) {
  const { id } = use(params);
  const [classroom, setClassroom] = useState<AdminClassroomRow | null>(null);
  const [loading, setLoading] = useState(true);

  const fetchClassroom = useCallback(async () => {
    const supabase = getSupabase();
    const { data } = await supabase
      .from("classrooms")
      .select(
        "id, name, team_a_name, team_b_name, join_code, active_subject_id, created_at, subjects(id, name, score_a, score_b, sort_order)"
      )
      .eq("id", id)
      .maybeSingle();

    if (data) {
      const row = data as AdminClassroomRow;
      row.subjects = [...(row.subjects ?? [])].sort((a, b) => a.sort_order - b.sort_order);
      setClassroom(row);
    }
    setLoading(false);
  }, [id]);

  useEffect(() => {
    fetchClassroom();
    const supabase = getSupabase();
    const channel = supabase.channel(`classroom:${id}`);
    channel
      .on("broadcast", { event: "score_update" }, ({ payload }) => {
        const { subject_id, score_a, score_b } = payload as {
          subject_id: string;
          score_a: number;
          score_b: number;
        };
        setClassroom((prev) =>
          prev
            ? {
                ...prev,
                subjects: prev.subjects.map((s) =>
                  s.id === subject_id ? { ...s, score_a, score_b } : s
                ),
              }
            : prev
        );
      })
      .on("broadcast", { event: "subject_change" }, ({ payload }) => {
        const { subject_id } = payload as { subject_id: string };
        setClassroom((prev) =>
          prev ? { ...prev, active_subject_id: subject_id } : prev
        );
      })
      .on("broadcast", { event: "classroom_refresh" }, () => {
        fetchClassroom();
      })
      .subscribe();

    return () => {
      supabase.removeChannel(channel);
    };
  }, [id, fetchClassroom]);

  if (loading) {
    return (
      <main className="flex min-h-screen items-center justify-center text-slate-400">
        Loading classroom...
      </main>
    );
  }

  if (!classroom) {
    return (
      <main className="mx-auto flex min-h-screen max-w-lg flex-col items-center justify-center px-5 text-center">
        <p className="text-slate-300">
          Classroom not found or requires Admin sign-in.
        </p>
        <Link href="/admin" className="mt-4 text-sm font-semibold text-blue-400 underline">
          Back to Admin
        </Link>
      </main>
    );
  }

  const activeSubject =
    classroom.subjects.find((s) => s.id === classroom.active_subject_id) ??
    classroom.subjects[0];

  return (
    <main className="mx-auto max-w-4xl px-5 py-8">
      <div className="flex items-center justify-between">
        <Link
          href="/admin"
          className="inline-flex items-center gap-1.5 text-sm font-semibold text-slate-400 hover:text-white"
        >
          <ArrowLeft className="h-4 w-4" />
          Admin
        </Link>
        <span className="inline-flex items-center gap-1.5 rounded-full bg-emerald-500/15 px-3 py-1 text-xs font-bold text-emerald-400">
          <Wifi className="h-3.5 w-3.5" />
          Live Sync • {classroom.join_code}
        </span>
      </div>

      <h1 className="mt-4 text-3xl font-extrabold text-white">{classroom.name}</h1>
      <p className="text-sm text-slate-400">
        Active Subject:{" "}
        <span className="font-bold uppercase text-blue-300">
          {activeSubject?.name ?? "General"}
        </span>
      </p>

      {/* Active Subject Big Scoreboard */}
      <section className="mt-6 grid grid-cols-2 gap-4">
        <div className="rounded-3xl bg-blue-800 p-6 text-center shadow-lg">
          <div className="text-sm font-bold uppercase tracking-widest text-blue-200">
            {classroom.team_a_name}
          </div>
          <div className="mt-2 text-7xl font-black tabular-nums text-white">
            {String(activeSubject?.score_a ?? 0).padStart(2, "0")}
          </div>
        </div>
        <div className="rounded-3xl bg-red-800 p-6 text-center shadow-lg">
          <div className="text-sm font-bold uppercase tracking-widest text-red-200">
            {classroom.team_b_name}
          </div>
          <div className="mt-2 text-7xl font-black tabular-nums text-white">
            {String(activeSubject?.score_b ?? 0).padStart(2, "0")}
          </div>
        </div>
      </section>

      {/* All Subjects Table */}
      <section className="mt-8 overflow-hidden rounded-2xl border border-slate-800 bg-slate-900/70">
        <table className="w-full text-left text-sm">
          <thead className="border-b border-slate-800 bg-slate-950/60 text-xs uppercase text-slate-400">
            <tr>
              <th className="px-4 py-3">Subject</th>
              <th className="px-4 py-3 text-right text-blue-300">{classroom.team_a_name}</th>
              <th className="px-4 py-3 text-right text-red-300">{classroom.team_b_name}</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800">
            {classroom.subjects.map((s) => (
              <tr
                key={s.id}
                className={s.id === activeSubject?.id ? "bg-blue-500/10" : ""}
              >
                <td className="px-4 py-3 font-semibold text-white">
                  {s.name}
                  {s.id === activeSubject?.id && (
                    <span className="ml-2 rounded bg-blue-500/20 px-1.5 py-0.5 text-[10px] font-bold text-blue-300">
                      ACTIVE
                    </span>
                  )}
                </td>
                <td className="px-4 py-3 text-right font-mono text-base font-bold text-blue-300">
                  {s.score_a}
                </td>
                <td className="px-4 py-3 text-right font-mono text-base font-bold text-red-300">
                  {s.score_b}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>
    </main>
  );
}
