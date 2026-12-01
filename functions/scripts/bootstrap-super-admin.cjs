#!/usr/bin/env node
'use strict';
/**
 * One-time bootstrap of the first SUPER_ADMIN. The app can never grant this role.
 *
 * Run from a trusted machine with credentials for the target project:
 *   gcloud auth application-default login
 *   node functions/scripts/bootstrap-super-admin.cjs --project <firebase-project-id> --email <email>
 *
 * The account must already exist: create it first with the app's normal sign-up.
 * Refuses to add a second SUPER_ADMIN unless --allow-additional is passed.
 */

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

async function bootstrapSuperAdmin({ auth, db, email, allowAdditional = false, now = Date.now() }) {
  const normalized = String(email ?? '').trim().toLowerCase();
  if (!EMAIL.test(normalized)) throw new Error('A valid --email is required.');
  let user;
  try {
    user = await auth.getUserByEmail(normalized);
  } catch (error) {
    if (error?.code === 'auth/user-not-found') throw new Error(`No account uses ${normalized}. Sign up in the app first, then rerun.`);
    throw error;
  }
  if (user.disabled) throw new Error('This account is disabled.');

  const existing = await db.collection('users').where('role', '==', 'SUPER_ADMIN').limit(10).get();
  const others = existing.docs.filter(doc => doc.id !== user.uid);
  if (others.length > 0 && !allowAdditional) {
    throw new Error(`A SUPER_ADMIN already exists (${others.map(doc => doc.data().email || doc.id).join(', ')}). Pass --allow-additional to add another.`);
  }

  const ref = db.collection('users').doc(user.uid);
  const profile = (await ref.get()).data() ?? {};
  const previousRole = profile.role ?? null;
  await ref.set({
    id: user.uid,
    email: normalized,
    displayName: profile.displayName || user.displayName || 'Administrator',
    role: 'SUPER_ADMIN',
    roleUpdatedBy: 'bootstrap-script',
    roleUpdatedAt: now
  }, { merge: true });
  // An account still holding an administrator-issued temporary password stays gated
  // (mustChangePassword is left untouched) until its owner replaces it.
  await auth.setCustomUserClaims(user.uid, { ...(user.customClaims ?? {}), role: 'SUPER_ADMIN' });
  await db.collection('auditLogs').doc().set({
    action: 'SUPER_ADMIN_BOOTSTRAPPED',
    actorUid: 'bootstrap-script',
    targetUid: user.uid,
    targetEmail: normalized,
    previousRole,
    newRole: 'SUPER_ADMIN',
    createdAt: now
  });
  return { uid: user.uid, email: normalized, previousRole };
}

async function main(argv) {
  const { parseArgs } = require('node:util');
  const { values } = parseArgs({
    args: argv,
    options: {
      project: { type: 'string' },
      email: { type: 'string' },
      'allow-additional': { type: 'boolean', default: false },
      yes: { type: 'boolean', default: false }
    }
  });
  if (!values.project || !values.email) {
    throw new Error('Usage: node functions/scripts/bootstrap-super-admin.cjs --project <firebase-project-id> --email <email> [--allow-additional] [--yes]');
  }

  const { initializeApp, applicationDefault } = require('firebase-admin/app');
  const usingEmulators = Boolean(process.env.FIRESTORE_EMULATOR_HOST || process.env.FIREBASE_AUTH_EMULATOR_HOST);
  initializeApp(usingEmulators ? { projectId: values.project } : { credential: applicationDefault(), projectId: values.project });

  if (!values.yes) {
    const readline = require('node:readline/promises');
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout });
    const answer = await rl.question(`Grant SUPER_ADMIN to ${values.email} in project "${values.project}"? Type the project ID to confirm: `);
    rl.close();
    if (answer.trim() !== values.project) throw new Error('Cancelled; nothing was changed.');
  }

  const result = await bootstrapSuperAdmin({
    auth: require('firebase-admin/auth').getAuth(),
    db: require('firebase-admin/firestore').getFirestore(),
    email: values.email,
    allowAdditional: values['allow-additional']
  });
  console.log(`SUPER_ADMIN granted to ${result.email} (uid ${result.uid}; previous role ${result.previousRole ?? 'none'}).`);
  console.log('Sign out and back in on the device (or open khowardataset://admin/login) to load the new role.');
}

if (require.main === module) {
  main(process.argv.slice(2)).catch(error => { console.error(error.message); process.exit(1); });
}

module.exports = { bootstrapSuperAdmin };
