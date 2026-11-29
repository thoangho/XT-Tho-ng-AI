const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validProjectPayload(uid, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    title: "Video Douyin Demo",
    videoUri: "sample://demo.mp4",
    durationMs: 15000,
    aspectRatio: "VERTICAL_9_16",
    translationEngine: "MULTI_TIER_FAILSAFE",
    voiceId: "vi-VN-HoaiMyNeural",
    voiceName: "Hoài Mỹ (Nữ - Miền Bắc)",
    speechRate: 0.9,
    pitch: 1.0,
    originalAudioVolume: 0.1,
    dubVoiceVolume: 1.0,
    maskYPercent: 75.0,
    maskHeightPercent: 9.0,
    maskOpacity: 0.95,
    subtitleFontSizeSp: 16,
    sample: false,
    segmentCount: 1,
    createdAt: now,
    updatedAt: now,
  };
}

function validSegmentPayload(uid, projectId, now = new Date(Date.now() - 2000)) {
  return {
    userId: uid,
    projectId,
    indexNumber: 1,
    startTimeMs: 0,
    endTimeMs: 2500,
    originalChinese: "你好",
    vietnameseText: "Xin chào",
    edited: false,
    approved: true,
    createdAt: now,
    updatedAt: now,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated user: cannot read or write profiles, projects, or segments", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("projects").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_1").set(
      validProjectPayload(ALICE_UID)
    )
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .collection("segments")
      .doc("seg_1")
      .set(validSegmentPayload(ALICE_UID, "proj_1"))
  );
});

test("Authenticated owner: valid user profile, project, and segment create/update/list succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Listing /users collection is explicitly denied
  await assertFails(aliceDb.collection("users").get());

  // Create project (NO @DocumentId `id` field)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .set(validProjectPayload(ALICE_UID, created))
  );

  // List owner's projects (including unfiltered subcollection list)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("projects").get()
  );

  // Partial update on project preserving createdAt and userId
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .update({
        title: "Video Douyin Updated",
        segmentCount: 2,
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Create segment when parent project exists
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .collection("segments")
      .doc("seg_1")
      .set(validSegmentPayload(ALICE_UID, "proj_1", created))
  );

  // Partial update on segment
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .collection("segments")
      .doc("seg_1")
      .update({
        vietnameseText: "Xin chào mọi người",
        edited: true,
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Atomic batch creating project + segment simultaneously succeeds via existsAfter
  const batch = aliceDb.batch();
  const proj2Ref = aliceDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_2");
  const seg2Ref = proj2Ref.collection("segments").doc("seg_1");
  batch.set(proj2Ref, validProjectPayload(ALICE_UID, created));
  batch.set(seg2Ref, validSegmentPayload(ALICE_UID, "proj_2", created));
  await assertSucceeds(batch.commit());
});

test("Cross-user isolation: Bob cannot read, list, update, or delete Alice's profile, projects, or segments", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    const now = new Date(Date.now() - 5000);
    await db.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("users").doc(ALICE_UID).collection("projects").doc("proj_1").set(
      validProjectPayload(ALICE_UID, now)
    );
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .collection("segments")
      .doc("seg_1")
      .set(validSegmentPayload(ALICE_UID, "proj_1", now));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("projects").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("projects").doc("proj_1").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .update({ title: "Hijacked", updatedAt: new Date(Date.now() - 500) })
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .collection("segments")
      .get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .delete()
  );
});

test("Security & validation bounds: reject extra keys, immutable tampering, future timestamps, and orphan segments", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .set(validProjectPayload(ALICE_UID, created))
  );

  // Reject ghost field / @DocumentId 'id' leakage
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_bad_id")
      .set({ ...validProjectPayload(ALICE_UID, created), id: "proj_bad_id" })
  );

  // Reject invalid enum
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_bad_enum")
      .set({ ...validProjectPayload(ALICE_UID, created), aspectRatio: "CINEMA_21_9" })
  );

  // Reject tampered future timestamp
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_future")
      .set(validProjectPayload(ALICE_UID, new Date(Date.now() + 60000)))
  );

  // Reject immutable createdAt update
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("proj_1")
      .update({
        createdAt: new Date(Date.now() - 500),
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Reject orphan segment whose parent project does not exist
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("non_existent_proj")
      .collection("segments")
      .doc("seg_1")
      .set(validSegmentPayload(ALICE_UID, "non_existent_proj", created))
  );

  // Reject invalid document ID with disallowed characters
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("projects")
      .doc("bad id with spaces")
      .set(validProjectPayload(ALICE_UID, created))
  );
});
