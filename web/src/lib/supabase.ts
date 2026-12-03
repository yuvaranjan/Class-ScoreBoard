import { createClient, SupabaseClient } from "@supabase/supabase-js";

const supabaseUrl =
  process.env.NEXT_PUBLIC_SUPABASE_URL ?? "https://zkyawzjiewknqpjphxmt.supabase.co";
const supabaseKey =
  process.env.NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY ??
  "sb_publishable_sw4E0R6k_NWaVNnRfG1jOQ_8OlwrQw1";

let browserClient: SupabaseClient | null = null;

const DEFAULT_FETCH_TIMEOUT_MS = 7500;

async function fetchWithTimeout(
  input: RequestInfo | URL,
  init?: RequestInit
): Promise<Response> {
  const controller = new AbortController();
  const timeoutId = setTimeout(() => controller.abort(), DEFAULT_FETCH_TIMEOUT_MS);

  const callerSignal = init?.signal;
  if (callerSignal) {
    if (callerSignal.aborted) {
      controller.abort();
    } else {
      callerSignal.addEventListener("abort", () => controller.abort(), { once: true });
    }
  }

  try {
    return await fetch(input, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timeoutId);
  }
}

export function getSupabase(): SupabaseClient {
  if (!browserClient) {
    browserClient = createClient(supabaseUrl, supabaseKey, {
      auth: {
        persistSession: true,
        autoRefreshToken: true,
      },
      global: {
        fetch: fetchWithTimeout,
      },
      realtime: {
        params: {
          eventsPerSecond: 20,
        },
      },
    });
  }
  return browserClient;
}

/**
 * Best-effort HTTP Broadcast fallback when the phone's WebSocket is disconnected
 * on 1-bar 4G, so the Smartboard still gets notified immediately after an RPC flush.
 */
export async function sendHttpBroadcast(
  classroomId: string,
  event: string,
  payload: Record<string, unknown> = {}
): Promise<boolean> {
  try {
    const res = await fetchWithTimeout(`${supabaseUrl}/realtime/v1/api/broadcast`, {
      method: "POST",
      headers: {
        apikey: supabaseKey,
        Authorization: `Bearer ${supabaseKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        messages: [
          {
            topic: `realtime:classroom:${classroomId}`,
            event,
            payload,
          },
        ],
      }),
    });
    return res.ok;
  } catch {
    return false;
  }
}
