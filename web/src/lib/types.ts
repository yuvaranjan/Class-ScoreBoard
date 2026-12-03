export interface Subject {
  id: string;
  name: string;
  score_a: number;
  score_b: number;
  sort_order: number;
}

export interface ClassroomSnapshot {
  classroom_id: string;
  name: string;
  team_a_name: string;
  team_b_name: string;
  join_code: string;
  active_subject_id: string | null;
  subjects: Subject[];
}

export interface AdminClassroomRow {
  id: string;
  name: string;
  team_a_name: string;
  team_b_name: string;
  join_code: string;
  active_subject_id: string | null;
  created_at: string;
  subjects: Subject[];
}

export interface QueuedAction {
  id: string;
  join_code: string;
  subject_id: string;
  type: "ADJUST" | "RESET" | "SET_SUBJECT";
  team?: "A" | "B";
  delta?: number;
}
