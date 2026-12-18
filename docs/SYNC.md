# ☁️ How sync works

Your notes always live on your phone. Sync keeps an extra copy somewhere else, so you have a backup and can read your notes on other devices.

## One note, one file

Every note becomes a small text file named after the note's id, like `3f2a9c1e-….md`. The top of the file holds the details (title, kind, tags, folder, pinned, dates) and the rest is the note itself, in Markdown. Any text editor, Obsidian, or GitHub can open these files.

```markdown
---
id: "3f2a9c1e-7b4d-4e0a-9f51-2c8d6b1a0e77"
type: "checklist"
title: "Shopping"
tags: ["home"]
pinned: false
folders: [{"id": "…", "name": "Home"}]
created: 1765960000000
updated: 1765960500000
deleted: false
---
- [ ] Milk
- [x] Bread
```

Budgets and trip plans keep their numbers in the header too, so they come back exactly as they were.

## When the same note changes in two places

The newest change wins. The other version is not thrown away: it is saved as a new note with "(conflict copy)" in its title, so you can compare and keep what you need.

## Deleted notes

A deleted note stays in the bin for 30 days and the deletion is passed on to your other copies. After 30 days, or when you tap **Delete forever**, its text is emptied here and, at the next sync, in your copies. Places that keep old versions of files, such as GitHub and some cloud drives, may still have the earlier text in their history.

## Voice notes

Recordings stay on the phone. The text written from them is synced.

## Setting up OB1 (Supabase)

> [!WARNING]
> The key in step 3 opens **everything** in its project. Make a new, free Supabase project only for QUASAR. Don't use one that already holds other data, such as your main OB1 memory.

1. Open that new Supabase project and go to **SQL Editor**.
2. Paste this and press **Run**:

   ```sql
   create table notes_sync (
     id text primary key,
     content text,
     rev text,
     updated_at timestamptz default now()
   );
   alter table notes_sync enable row level security;
   create policy "owner only" on notes_sync
     for all to service_role using (true) with check (true);
   ```

3. In **Project Settings → API**, copy the **Project URL** and the **service role** key.
4. In QUASAR go to **Settings → Sync → OB1**, paste both, and tap **Sync now**.

The service role key can read and write everything in that project, so keep it only on your own phone. QUASAR stores it locked with the phone's security chip.
