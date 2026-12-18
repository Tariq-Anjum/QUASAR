# ☁️ How sync works

Your notes always live on your phone. Sync keeps an extra copy somewhere else, so you can read your notes on other devices. To save a password-locked copy with recordings, use [Backup](BACKUP.md).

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

## Setting up Supabase

Make a new Supabase project just for QUASAR. The secret key gives full access to the project, including other tables you might add later.

1. Open **SQL Editor** in your new project.
2. Paste this setup SQL and press **Run**:

   ```sql
   create table if not exists notes_sync (
     id text primary key,
     content text,
     rev text,
     updated_at timestamptz default now()
   );
   alter table notes_sync enable row level security;
   revoke all on notes_sync from anon, authenticated;
   grant select, insert, update, delete on notes_sync to service_role;
   ```

3. Open **Settings → API Keys** and copy or create a **Secret key**. A legacy **service_role** key works too. Get the **Project URL** from the project's Connect panel.
4. In QUASAR open **Settings → Sync → Supabase**, paste the Project URL and your key, and tap **Sync now**.

Keep the key on your own phone. QUASAR locks it with Android Keystore. Supabase keeps a readable copy of your notes in the project.
