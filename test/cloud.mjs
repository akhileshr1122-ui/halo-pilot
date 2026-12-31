// A stand-in for Supabase: the real setup.sql in a real Postgres, behind the few addresses that Halo Bot uses.
import http from 'http'; import fs from 'fs'; import crypto from 'crypto'; import {createRequire} from 'module'; import path from 'path'; import {pathToFileURL} from 'url';
const {PGlite} = await import(pathToFileURL(createRequire(path.join(process.argv[2], 'x.js')).resolve('@electric-sql/pglite')).href.replace(/dist\/index\.cjs$/, 'dist/index.js'));
const db = new PGlite(), A = '00000000-0000-0000-0000-00000000000a'; let challenge = '', refresh = 0;
await db.exec(`create role anon; create role authenticated; create schema auth; create schema storage; grant usage on schema public,auth,storage to anon,authenticated;
create table auth.users(id uuid primary key); create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('t.u',true),'')::uuid $$;
create table storage.buckets(id text primary key,name text,public bool,file_size_limit bigint); create table storage.objects(bucket_id text,name text); alter table storage.objects enable row level security;
create function storage.foldername(n text) returns text[] language sql as $$ select (string_to_array(n,'/'))[1:array_length(string_to_array(n,'/'),1)-1] $$;`);
await db.exec(fs.readFileSync(process.argv[3], 'utf8')); await db.exec(`insert into auth.users values('${A}')`);
const val = v => v !== null && typeof v === 'object' ? JSON.stringify(v) : v, id = s => { if (!/^[a-z_]+$/.test(s)) throw Error('name ' + s); return s };
const out = rows => rows.map(r => Object.fromEntries(Object.entries(r).map(([k, v]) => [k, v instanceof Date ? v.toISOString().replace('Z', '000+00:00') : v])));
const as = (f) => db.transaction(async t => { await t.exec(`set local t.u='${A}'; set local role authenticated; set local timezone='UTC'`); return f(t) });
const where = (q, p) => { const w = []; for (const [k, v] of q) { if (['select', 'order', 'limit', 'on_conflict'].includes(k)) continue; const m = /^(eq|gt)\.(.*)$/s.exec(v), n = /^in\.\((.*)\)$/.exec(v); if (m) { p.push(m[2]); w.push(`${id(k)}${m[1] === 'eq' ? '=' : '>'}$${p.length}`) } else if (n) { w.push(`${id(k)} in (${n[1].split(',').map(x => `'${id(x)}'`)})`) } else throw Error('filter ' + v) } return w.length ? ' where ' + w.join(' and ') : '' };
// "changed" keeps its microseconds, as PostgREST gives it.
const cols = s => s.split(',').map(id).map(c => ['changed', 'at', 'seen', 'until'].includes(c) ? `to_char(${c} at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"+00:00"') as ${c}` : c).join(',');
http.createServer(async (q, r) => {
  if (q.headers['x-http-method-override']) q.method = q.headers['x-http-method-override']; const u = new URL(q.url, 'http://x'); let b = ''; for await (const c of q) b += c; const give = (c, o) => { r.writeHead(c, {'content-type': 'application/json'}); r.end(o === undefined ? '' : JSON.stringify(o)) };
  try {
    if (u.pathname === '/test/sql') return give(200, out((await db.query(b)).rows));
    if (q.headers.apikey === undefined && !u.pathname.endsWith('/authorize')) return give(401, {message: 'No API key found'});
    if (u.pathname === '/auth/v1/authorize') { if (u.searchParams.get('provider') !== 'google') return give(400, {msg: 'Unsupported provider: provider is not enabled'}); challenge = u.searchParams.get('code_challenge'); r.writeHead(302, {location: u.searchParams.get('redirect_to') + '?code=good-code'}); return r.end() }
    if (u.pathname === '/auth/v1/token') { const a = JSON.parse(b); if (u.searchParams.get('grant_type') === 'pkce' ? a.auth_code !== 'good-code' || crypto.createHash('sha256').update(a.code_verifier).digest('base64url') !== challenge : a.refresh_token !== 'r' + refresh) return give(400, {error_code: 'bad', msg: 'Invalid Refresh Token'}); refresh++; return give(200, {access_token: 'token-' + refresh, refresh_token: 'r' + refresh, expires_in: 80, user: {id: A, email: 'me@example.com'}}) }
    if (u.pathname === '/auth/v1/logout') return give(204);
    if (!/^Bearer token-/.test(q.headers.authorization || '')) return give(401, {message: 'JWT expired'});
    const t = u.pathname.replace('/rest/v1/', ''), p = [];
    if (t.startsWith('rpc/')) { const a = JSON.parse(b), k = Object.keys(a), f = id(t.slice(4)); const x = await as(d => d.query(`select * from public.${f}(${k.map((n, i) => `${id(n)} => $${i + 1}`)})`, k.map(n => val(a[n])))); return give(200, f === 'halo_take' ? out(x.rows) : Object.values(out(x.rows)[0])[0]) }
    if (q.method === 'GET') { const o = u.searchParams.get('order'), l = +u.searchParams.get('limit'); return give(200, out((await as(d => d.query(`select ${cols(u.searchParams.get('select'))} from (select * from public.${id(t)}${where(u.searchParams, p)}${o ? ' order by ' + id(o.split('.')[0]) + (o.endsWith('desc') ? ' desc' : '') : ''}${l ? ' limit ' + l : ''}) x`, p))).rows)) }
    if (q.method === 'POST') { let a = JSON.parse(b); a = Array.isArray(a) ? a : [a]; const k = Object.keys(a[0]).map(id), c = u.searchParams.get('on_conflict'); await as(async d => { for (const x of a) await d.query(`insert into public.${id(t)}(${k}) values(${k.map((_, i) => '$' + (i + 1))})${c ? ` on conflict (${c.split(',').map(id)}) ` + (q.headers.prefer.includes('merge') ? 'do update set ' + k.map(n => `${n}=excluded.${n}`) : 'do nothing') : ''}`, k.map(n => val(x[n]))) }); return give(201) }
    if (q.method === 'PATCH') { const a = JSON.parse(b), s = Object.keys(a).map(n => { p.push(val(a[n])); return `${id(n)}=$${p.length}` }); const w = where(u.searchParams, p); const x = await as(d => d.query(`update public.${id(t)} set ${s}${w} returning *`, p)); return q.headers.prefer?.includes('representation') ? give(200, out(x.rows)) : give(204) }
    give(405, {message: 'no'});
  } catch (e) { console.log(q.method, q.url, b.slice(0, 400), e.message); give(e.code === '23505' ? 409 : 400, {code: e.code, message: e.message}) }
}).listen(8096, '127.0.0.1', () => console.log('ready'));
