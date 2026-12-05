import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFile,writeFile} from 'node:fs/promises';
import {createHash} from 'node:crypto';
import {DatabaseSync} from 'node:sqlite';
import {join} from 'node:path';
import {fixture,password} from './support.mjs';

test('tunnel invitations bind a phone key, publish only a restricted peer and reject every LAN/spoofed claim',async()=>{
 const f=await fixture({enrollment:true});
 try{
  const owner=await f.login(),user=(await f.request('/api/snapshot',{token:owner})).data.actor.user_id;
  const publicKey=Buffer.alloc(32,91).toString('base64');
  const issue=()=>f.request('/api/enrollment/tunnel-invitations',{token:owner,body:{user_id:user,public_key:publicKey}});
  assert.equal((await issue()).status,403);
  await f.request('/api/reauth',{token:owner,body:{password}});
  const first=await issue();assert.equal(first.status,200);
  const payload=JSON.parse(Buffer.from(first.data.code.split('#')[1],'base64url'));
  assert.equal(payload.version,2);assert.equal(payload.url,'https://10.82.0.1:8443/api/enrollment');
  assert.equal(payload.tunnel.public_key,publicKey);assert(!('private_key' in payload.tunnel));
  const claim={token:payload.token,public_key:publicKey,claim_secret:'a'.repeat(64),name:'Never touches management'};
  assert.equal((await f.request('/api/enrollment/claim',{body:claim})).status,403);
  assert.equal((await f.request('/api/enrollment/claim',{base:f.device,body:claim,headers:{'X-Forwarded-For':'10.82.0.2'}})).status,403);
  assert.equal((await f.request('/api/enrollment/claim',{base:f.device,body:claim,token:owner})).status,403);
  assert.equal((await issue()).data.code,first.data.code);
  const before=JSON.parse(await readFile(join(f.data,'peers.json')));assert.equal(before.peers.length,1);
  assert.equal(before.peers[0].public_key,publicKey);assert.equal(before.peers[0].address,'10.82.0.2/32');
  const db=new DatabaseSync(join(f.data,'field-notes.sqlite3'));
  try{db.prepare('UPDATE devices SET expires=? WHERE id=?').run(Math.floor(Date.now()/1000)-1,first.data.device_id)}finally{db.close()}
  assert.equal((await issue()).status,409,'An expired peer address remains reserved before root removal acknowledgement');
  const raw=await readFile(join(f.data,'peers.json')),manifest=JSON.parse(raw);assert.deepEqual(manifest.peers,[]);
  await writeFile(f.peerStatus,JSON.stringify({version:1,digest:createHash('sha256').update(raw).digest('hex'),applied_at:Math.floor(Date.now()/1000),peers:[],error:null}),{mode:0o600});
  const next=await issue();assert.equal(next.status,200);assert.notEqual(next.data.device_id,first.data.device_id);
  assert.notEqual(next.data.code,first.data.code);
 }finally{await f.close()}
});

test('Android profile companions go through the management routes and revoking their phone needs an explicit choice',async()=>{
 const f=await fixture({enrollment:true});
 try{
  const owner=await f.login(),user=(await f.request('/api/snapshot',{token:owner})).data.actor.user_id;
  await f.request('/api/reauth',{token:owner,body:{password}});
  const key=(n)=>Buffer.alloc(32,n).toString('base64');
  const issue=(body)=>f.request('/api/enrollment/tunnel-invitations',{token:owner,body:{user_id:user,...body}});
  const phone=(await issue({public_key:key(101)})).data.device_id;
  // Only a paired, active phone takes profiles.
  assert.equal((await issue({public_key:key(102),companion_of:phone,profile:'Work'})).status,409);
  assert.equal((await issue({public_key:key(102),profile:'Work'})).status,400);
  // The fixture cannot complete a real tunnel claim; the Rust tests do. Mark the phone active.
  const db=new DatabaseSync(join(f.data,'field-notes.sqlite3'));
  try{db.prepare("UPDATE devices SET state='active',expires=0 WHERE id=?").run(phone)}finally{db.close()}
  const work=await issue({public_key:key(102),companion_of:phone,profile:'Work'});
  assert.equal(work.status,200);
  const payload=JSON.parse(Buffer.from(work.data.code.split('#')[1],'base64url'));
  assert.deepEqual(Object.keys(payload).sort(),['ca','expires','role','token','tunnel','url','user','version']);
  const devices=(await f.request('/api/enrollment/devices',{token:owner})).data.devices;
  const row=(id)=>devices.find(d=>d.id===id);
  assert.equal(row(work.data.device_id).companion_of,phone);
  assert.equal(row(work.data.device_id).profile,'Work');
  assert.equal(row(phone).live_profiles,1);assert.equal(row(phone).can_add_profile,true);
  assert.equal(row(work.data.device_id).can_add_profile,false);
  const revoke=(body)=>f.request(`/api/enrollment/devices/${phone}/revoke`,{token:owner,body});
  assert.equal((await revoke({include_companions:'yes'})).status,400);
  const ask=await revoke({});assert.equal(ask.status,409);assert.match(ask.data.error,/1 other Android profile/);
  const done=await revoke({include_companions:true});
  assert.equal(done.status,200);assert.equal(done.data.companions_revoked,1);
  const after=(await f.request('/api/enrollment/devices',{token:owner})).data.devices;
  for(const id of [phone,work.data.device_id])assert.equal(after.find(d=>d.id===id).state,'revoking');
 }finally{await f.close()}
});
