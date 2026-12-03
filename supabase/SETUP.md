# Supabase Setup Guide (ClassScoreBoard v2)

Your Supabase project is configured for:
- **URL:** `https://zkyawzjiewknqpjphxmt.supabase.co`
- **Publishable Key:** `sb_publishable_sw4E0R6k_NWaVNnRfG1jOQ_8OlwrQw1`

## Step 1: Run the v2 SQL Migration
1. Open the **SQL Editor** in your Supabase dashboard:
   `https://supabase.com/dashboard/project/zkyawzjiewknqpjphxmt/sql/new`
2. Copy the entire contents of `supabase/migrations/001_v2_schema.sql` and click **Run**.

## Step 2: Create Your Admin Account
Only users listed in `public.admins` can log into `/admin` and create classrooms or generate join codes.

1. In Supabase Dashboard, go to **Authentication -> Users -> Add user -> Create new user**.
2. Enter your admin email and password, check **Auto Confirm User**, and create the user.
3. Copy the new user's **UID** (UUID) and run this in the SQL Editor:
   ```sql
   insert into public.admins (user_id, email)
   values ('YOUR-USER-UUID-HERE', 'your-admin-email@example.com');
   ```

## Step 3: Deploy `web/` to Vercel
1. Import the repository in Vercel and set **Root Directory** to `web`.
2. Add these Environment Variables in Vercel:
   - `NEXT_PUBLIC_SUPABASE_URL` = `https://zkyawzjiewknqpjphxmt.supabase.co`
   - `NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY` = `sb_publishable_sw4E0R6k_NWaVNnRfG1jOQ_8OlwrQw1`
3. Deploy!
   - Open `/admin` to create classrooms, add subjects, and view **Join Codes** / **Remote Links**.
   - Open `/remote` on any phone and tap **Install App** (Add to Home Screen) to use the low-bandwidth PWA companion.
