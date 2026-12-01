const {test,before,after}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const {initializeTestEnvironment,assertFails,assertSucceeds}=require('@firebase/rules-unit-testing');
const {doc,setDoc,updateDoc,getDoc}=require('firebase/firestore');
let env,db,auth,api;
before(async()=>{
 process.env.GCLOUD_PROJECT='demo-khowar';
 api=require('./lib/index');
 db=require('firebase-admin/firestore').getFirestore();auth=require('firebase-admin/auth').getAuth();
 env=await initializeTestEnvironment({projectId:'demo-khowar',firestore:{host:'127.0.0.1',port:8080,rules:fs.readFileSync('../firestore.rules','utf8')}});
 for(const [uid,role] of [['contributor','CONTRIBUTOR'],['reader','CONTRIBUTOR'],['validator','VALIDATOR'],['expert','EXPERT'],['moderator','MODERATOR'],['admin','ADMIN'],['super','SUPER_ADMIN'],['admin-candidate','CONTRIBUTOR']]){
  await auth.createUser({uid,email:uid+'@test.invalid'});await db.collection('users').doc(uid).set({role,displayName:uid});
 }
});
after(async()=>{await env?.cleanup();await require('firebase-admin/app').deleteApp(require('firebase-admin/app').getApp());});
const call=(name,uid,data)=>api[name].run({auth:{uid,token:{}},data});
const word={khowarWord:'کھوار',normalizedKhowarWord:'کھوار',englishMeaning:'Khowar',urduMeaning:'',transliteration:'',partOfSpeech:'NOUN',dialectId:'Central',regionId:'Chitral',licenseId:'CC-BY-SA-4.0'};
test('submission retries are idempotent and cannot choose lifecycle or owner',async()=>{
 const data={collection:'lexicon',recordId:'word-one',record:{...word,dataStage:'RELEASED',ownerUid:'super'},consent:true,consentVersion:'1.0'};
 await call('submitDataset','contributor',data);await call('submitDataset','contributor',data);
 const row=(await db.doc('lexicon/word-one').get()).data();assert.equal(row.ownerUid,'contributor');assert.equal(row.dataStage,'RAW');
 await assert.rejects(call('submitDataset','validator',data));
});
test('self review fails and a reviewer decision is stored with audit',async()=>{
 const data={collection:'lexicon',recordId:'self',record:word,consent:true,consentVersion:'1.0'};
 await call('submitDataset','validator',data);
 await assert.rejects(call('reviewSubmission','validator',{collection:'lexicon',recordId:'self',decision:'APPROVED',comments:'checked',confidenceScore:4}));
 await call('reviewSubmission','expert',{collection:'lexicon',recordId:'self',decision:'APPROVED',comments:'checked',confidenceScore:4});
 assert.equal((await db.doc('lexicon/self').get()).data().status,'APPROVED');
 assert.equal((await db.doc('validation_reviews/lexicon_self_expert').get()).data().validatorId,'expert');
});
test('rules prohibit client lifecycle injection and expose pending only to owner/reviewers',async()=>{
 const contributor=env.authenticatedContext('contributor').firestore();const outsider=env.authenticatedContext('outsider').firestore();const validator=env.authenticatedContext('validator').firestore();
 await assertFails(setDoc(doc(contributor,'lexicon','injected'),{...word,status:'SUBMITTED',ownerUid:'contributor',dataStage:'RELEASED'}));
 await assertFails(getDoc(doc(outsider,'lexicon','word-one')));
 await assertSucceeds(getDoc(doc(contributor,'lexicon','word-one')));
 await assertSucceeds(getDoc(doc(validator,'lexicon','word-one')));
 await assertFails(updateDoc(doc(contributor,'users','contributor'),{role:'SUPER_ADMIN'}));
});
test('community replies update counters atomically and retries do not double count',async()=>{
 await db.doc('communityPosts/post').set({ownerUid:'contributor',answerCount:0,voteScore:0});
 const data={postId:'post',commentId:'comment-one',body:'Helpful reply'};
 await call('addCommunityComment','validator',data);await call('addCommunityComment','validator',data);
 assert.equal((await db.doc('communityPosts/post').get()).data().answerCount,1);
 await assertFails(updateDoc(doc(env.authenticatedContext('validator').firestore(),'communityPosts/post/comments/comment-one'),{accepted:true}));
});
test('withdrawn records are excluded from research export',async()=>{
 await db.doc('lexicon/exportable').set({...word,id:'exportable',createdAt:Date.now(),ownerUid:'contributor',contributorId:'contributor',status:'APPROVED',dataStage:'RESEARCH_READY',consentGranted:true});
 const before=await call('listDataset','expert',{collection:'lexicon',export:true});assert.ok(before.records.some(x=>x.id==='exportable'));
 await call('withdrawConsent','contributor',{collection:'lexicon',recordId:'exportable'});
 assert.equal((await db.doc('lexicon/exportable').get()).data().status,'ARCHIVED');
 const after=await call('listDataset','expert',{collection:'lexicon',export:true});assert.ok(!after.records.some(x=>x.id==='exportable'));
});
test('admin cannot demote super admin',async()=>{
 await assert.rejects(call('setUserRole','admin',{targetUid:'super',role:'CONTRIBUTOR',reason:'Security test'}));
 assert.equal((await db.doc('users/super').get()).data().role,'SUPER_ADMIN');
});

test('admin can appoint an admin but cannot appoint a super admin',async()=>{
 await call('setUserRole','admin',{targetUid:'admin-candidate',role:'ADMIN',reason:'Approved administrator'});
 assert.equal((await db.doc('users/admin-candidate').get()).data().role,'ADMIN');
 await assert.rejects(call('setUserRole','admin',{targetUid:'reader',role:'SUPER_ADMIN',reason:'Security test'}));
 assert.equal((await db.doc('users/reader').get()).data().role,'CONTRIBUTOR');
});

test('admin provisioning always creates ADMIN and ignores role injection',async()=>{
 const result=await call('provisionManagedAccount','admin',{email:'created-admin@test.invalid',temporaryPassword:'temporary-1234',displayName:'Created Admin',region:'Chitral',role:'SUPER_ADMIN'});
 assert.equal(result.role,'ADMIN');
 const created=await auth.getUserByEmail('created-admin@test.invalid');
 assert.equal(created.customClaims.role,'ADMIN');
 assert.equal((await db.doc(`users/${created.uid}`).get()).data().role,'ADMIN');
});

test('withdrawal prevents queued records being uploaded later and sends public tombstones',async()=>{
 const createdAt=Date.now()-10000;
 await call('withdrawConsent','contributor',{collection:'sentences'});
 await assert.rejects(call('submitDataset','contributor',{collection:'lexicon',recordId:'late',record:{...word,createdAt},consent:true,consentVersion:'1.0'}));
 const result=await call('listDataset','validator',{collection:'lexicon'});
 assert.ok(result.records.some(x=>x.id==='exportable'&&x.status==='ARCHIVED'));
 const publicResult=await call('listDataset','reader',{collection:'lexicon'});
 assert.deepEqual(publicResult.records.find(x=>x.id==='exportable'),{id:'exportable',tombstone:true});
});
test('concurrent opposite review decisions cannot both commit',async()=>{
 await db.doc('lexicon/race').set({...word,id:'race',createdAt:Date.now(),ownerUid:'contributor',contributorId:'contributor',status:'SUBMITTED',consentGranted:true,dataStage:'RAW'});
 const data={collection:'lexicon',recordId:'race',comments:'Independent review',confidenceScore:4};
 const results=await Promise.allSettled([call('reviewSubmission','validator',{...data,decision:'APPROVED'}),call('reviewSubmission','expert',{...data,decision:'REJECTED'})]);
 assert.equal(results.filter(x=>x.status==='fulfilled').length,1);
});

test('profile updates preserve the protected server role',async()=>{
 const result=await call('saveProfile','expert',{displayName:'Expert reviewer',region:'Chitral',role:'SUPER_ADMIN'});
 assert.equal(result.role,'EXPERT');
 assert.equal((await db.doc('users/expert').get()).data().role,'EXPERT');
});

test('new public profiles are contributors even if a non-managed claim is present',async()=>{
 await auth.createUser({uid:'public-profile',email:'public-profile@test.invalid'});
 await auth.setCustomUserClaims('public-profile',{role:'ADMIN'});
 const result=await call('saveProfile','public-profile',{displayName:'Public Profile',region:'Chitral'});
 assert.equal(result.role,'CONTRIBUTOR');
 assert.equal((await db.doc('users/public-profile').get()).data().role,'CONTRIBUTOR');
});

test('anonymous browsing accounts cannot submit records or community replies',async()=>{
 await auth.createUser({uid:'anonymous'});
 await assert.rejects(call('submitDataset','anonymous',{collection:'lexicon',recordId:'anonymous-word',record:word,consent:true,consentVersion:'1.0'}));
 await assert.rejects(call('addCommunityComment','anonymous',{postId:'post',commentId:'anonymous-comment',body:'A reply'}));
});

test('provisioned admins hold no authority until the temporary password is replaced',async()=>{
 const created=await call('provisionManagedAccount','admin',{email:'pending-admin@test.invalid',temporaryPassword:'temporary-1234',displayName:'Pending Admin',region:'Chitral'});
 const rbac=await call('getMyRbac',created.uid,{});
 assert.equal(rbac.role,'ADMIN');assert.equal(rbac.mustChangePassword,true);
 await assert.rejects(call('setUserRole',created.uid,{targetUid:'reader',role:'VALIDATOR',reason:'Escalation attempt'}),{code:'failed-precondition'});
 await assert.rejects(call('provisionManagedAccount',created.uid,{email:'second@test.invalid',temporaryPassword:'temporary-1234',displayName:'Second',region:'Chitral'}),{code:'failed-precondition'});
 await assert.rejects(call('createDatasetDraft',created.uid,{version:'pending-v1',name:'Draft'}),{code:'failed-precondition'});
 assert.equal((await db.doc('users/reader').get()).data().role,'CONTRIBUTOR');
 const pending=env.authenticatedContext(created.uid).firestore();
 await assertSucceeds(getDoc(doc(pending,'users',created.uid)));
 await assertFails(getDoc(doc(pending,'users','contributor')));
 await assertFails(getDoc(doc(pending,'auditLogs','any')));
 await db.doc(`users/${created.uid}`).set({mustChangePassword:false},{merge:true});
 await assertSucceeds(getDoc(doc(env.authenticatedContext(created.uid).firestore(),'users','contributor')));
});

test('moderators resolve reports, which releases the stage-transition hold',async()=>{
 await db.doc('lexicon/reported').set({...word,id:'reported',createdAt:Date.now(),ownerUid:'contributor',contributorId:'contributor',status:'APPROVED',dataStage:'RAW',consentGranted:true});
 await call('reportDataset','reader',{collection:'lexicon',recordId:'reported',category:'Incorrect meaning',description:'The English meaning is wrong.'});
 assert.equal((await db.doc('lexicon/reported').get()).data().moderationOpen,true);
 const reports=await db.collection('moderationReports').where('recordId','==','reported').get();
 assert.equal(reports.size,1);assert.equal(reports.docs[0].data().category,'Incorrect meaning');
 await assert.rejects(call('transitionDataStage','validator',{collection:'lexicon',recordId:'reported',targetStage:'QUALITY_CHECKED'}));
 await assert.rejects(call('resolveDatasetReports','contributor',{collection:'lexicon',recordId:'reported',notes:'Not my call'}));
 await call('resolveDatasetReports','moderator',{collection:'lexicon',recordId:'reported',notes:'Meaning corrected by contributor.'});
 assert.equal((await db.doc('lexicon/reported').get()).data().moderationOpen,false);
 assert.equal((await reports.docs[0].ref.get()).data().status,'RESOLVED');
 await call('transitionDataStage','validator',{collection:'lexicon',recordId:'reported',targetStage:'QUALITY_CHECKED'});
 assert.equal((await db.doc('lexicon/reported').get()).data().dataStage,'QUALITY_CHECKED');
});

test('moderators can remove a reported record, which tombstones it for other clients',async()=>{
 await db.doc('lexicon/abusive').set({...word,id:'abusive',createdAt:Date.now(),ownerUid:'contributor',contributorId:'contributor',status:'APPROVED',dataStage:'RESEARCH_READY',consentGranted:true});
 await call('reportDataset','reader',{collection:'lexicon',recordId:'abusive',category:'Offensive',description:'This entry is offensive.'});
 await assert.rejects(call('resolveDatasetReports','moderator',{collection:'lexicon',recordId:'abusive',notes:'Removing it',outcome:'DELETE'}),{code:'invalid-argument'});
 await call('resolveDatasetReports','moderator',{collection:'lexicon',recordId:'abusive',notes:'Confirmed offensive content.',outcome:'REMOVE'});
 const row=(await db.doc('lexicon/abusive').get()).data();
 assert.equal(row.status,'REJECTED');assert.equal(row.moderationOpen,false);assert.equal(row.wasPublic,true);assert.equal(row.removedByModeration,true);
 const publicResult=await call('listDataset','reader',{collection:'lexicon'});
 assert.deepEqual(publicResult.records.find(x=>x.id==='abusive'),{id:'abusive',tombstone:true});
 const exported=await call('listDataset','expert',{collection:'lexicon',export:true});
 assert.ok(!exported.records.some(x=>x.id==='abusive'));
});

test('moderators cannot resolve reports on their own records',async()=>{
 await db.doc('lexicon/moderator-own').set({...word,id:'moderator-own',createdAt:Date.now(),ownerUid:'moderator',contributorId:'moderator',status:'APPROVED',dataStage:'RAW',consentGranted:true});
 await call('reportDataset','reader',{collection:'lexicon',recordId:'moderator-own',description:'Please check this entry.'});
 await assert.rejects(call('resolveDatasetReports','moderator',{collection:'lexicon',recordId:'moderator-own',notes:'Looks fine to me.'}),{code:'permission-denied'});
 assert.equal((await db.doc('lexicon/moderator-own').get()).data().moderationOpen,true);
});

test('super admin bootstrap promotes an existing account once and is audited',async()=>{
 const {bootstrapSuperAdmin}=require('./scripts/bootstrap-super-admin.cjs');
 await auth.createUser({uid:'founder',email:'founder@test.invalid'});
 await db.doc('users/founder').set({role:'CONTRIBUTOR',displayName:'Founder'});
 await assert.rejects(bootstrapSuperAdmin({auth,db,email:'nobody@test.invalid'}),/Sign up in the app first/);
 await assert.rejects(bootstrapSuperAdmin({auth,db,email:'founder@test.invalid'}),/already exists/);
 assert.equal((await db.doc('users/founder').get()).data().role,'CONTRIBUTOR');
 const result=await bootstrapSuperAdmin({auth,db,email:'Founder@test.invalid',allowAdditional:true});
 assert.equal(result.previousRole,'CONTRIBUTOR');
 assert.equal((await db.doc('users/founder').get()).data().role,'SUPER_ADMIN');
 assert.equal((await db.doc('users/founder').get()).data().displayName,'Founder');
 assert.equal((await auth.getUser('founder')).customClaims.role,'SUPER_ADMIN');
 assert.equal((await call('getMyRbac','founder',{})).role,'SUPER_ADMIN');
 const audit=await db.collection('auditLogs').where('action','==','SUPER_ADMIN_BOOTSTRAPPED').get();
 assert.equal(audit.size,1);assert.equal(audit.docs[0].data().targetUid,'founder');
});
