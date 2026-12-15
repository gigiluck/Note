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

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

function buildMeetingPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    title: "Rapat Perencanaan Q1",
    transcript: "[00:05] Pembicara 1: Kita mulai rapat sinkronisasi produk.",
    summary: "Membahas jadwal rilis fitur Q1 dan pembagian tugas tim.",
    topics: ["Jadwal Rilis", "Produk"],
    durationSeconds: 125,
    starred: false,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function buildActionItemPayload(uid, meetingId = "meet_1", overrides = {}) {
  const now = new Date(Date.now() - 2000);
  return {
    userId: uid,
    meetingId,
    meetingTitle: "Rapat Perencanaan Q1",
    title: "Siapkan dokumen spesifikasi API",
    assignee: "Budi",
    dueDateHint: "Jumat ini",
    priority: "HIGH",
    completed: false,
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

test("Unauthenticated user cannot read or write meetings or actionItems", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("meetings").get()
  );
  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("meetings")
      .doc("meet_1")
      .set(buildMeetingPayload(ALICE_UID))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("actionItems").get()
  );
});

test("Owner can create, read, list, update, and delete meetings matching Kotlin repository", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const meetingsCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("meetings");

  await assertSucceeds(
    meetingsCol.doc("meet_1").set(buildMeetingPayload(ALICE_UID))
  );
  await assertSucceeds(meetingsCol.get());
  await assertSucceeds(meetingsCol.doc("meet_1").get());

  // Star toggle branch
  await assertSucceeds(
    meetingsCol.doc("meet_1").update({
      starred: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Content edit branch (preserving createdAt)
  await assertSucceeds(
    meetingsCol.doc("meet_1").update({
      title: "Rapat Perencanaan Q1 (Final)",
      summary: "Ringkasan diperbarui dengan keputusan final.",
      localAudioFileName: "meeting_meet_1.wav",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(meetingsCol.doc("meet_1").delete());
});

test("Rejects @DocumentId 'id' in payload, immutable createdAt change, oversized title, and future timestamp", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const meetingsCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("meetings");

  await assertSucceeds(
    meetingsCol.doc("meet_1").set(buildMeetingPayload(ALICE_UID))
  );

  // Reject extra 'id' field on create
  await assertFails(
    meetingsCol
      .doc("meet_2")
      .set(buildMeetingPayload(ALICE_UID, { id: "meet_2" }))
  );

  // Reject immutable createdAt update
  await assertFails(
    meetingsCol.doc("meet_1").update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Reject future timestamp
  await assertFails(
    meetingsCol
      .doc("meet_3")
      .set(
        buildMeetingPayload(ALICE_UID, {
          createdAt: new Date(Date.now() + 60000),
        })
      )
  );

  // Reject oversized title (> 150 chars)
  await assertFails(
    meetingsCol
      .doc("meet_4")
      .set(buildMeetingPayload(ALICE_UID, { title: "A".repeat(151) }))
  );
});

test("Cross-user isolation blocks Bob from reading or modifying Alice's meetings and actionItems", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("meetings")
      .doc("meet_1")
      .set(buildMeetingPayload(ALICE_UID));
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("actionItems")
      .doc("item_1")
      .set(buildActionItemPayload(ALICE_UID, "meet_1"));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("meetings")
      .doc("meet_1")
      .get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("meetings").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("actionItems")
      .doc("item_1")
      .update({ completed: true, updatedAt: new Date(Date.now() - 500) })
  );
});

test("Owner can manage actionItems and query by meetingId", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const itemsCol = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("actionItems");

  await assertSucceeds(
    itemsCol.doc("item_1").set(buildActionItemPayload(ALICE_UID, "meet_1"))
  );

  await assertSucceeds(itemsCol.where("meetingId", "==", "meet_1").get());

  // Toggle completed branch
  await assertSucceeds(
    itemsCol.doc("item_1").update({
      completed: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject invalid priority enum
  await assertFails(
    itemsCol
      .doc("item_2")
      .set(
        buildActionItemPayload(ALICE_UID, "meet_1", { priority: "URGENT" })
      )
  );
});
