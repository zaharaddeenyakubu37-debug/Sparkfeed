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
const CHARLIE_UID = "charlie_789";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msOffset = 2000) {
  return new Date(Date.now() - msOffset);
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

test("Unauthenticated user: cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("posts").where("visibility", "==", "PUBLIC").get());
  await assertFails(unauthDb.collection("publicProfiles").where("visibility", "==", "PUBLIC").get());
  await assertFails(unauthDb.collection("chatRooms").where("visibility", "==", "PUBLIC").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("posts").doc("post_1").set({
      userId: ALICE_UID,
      authorName: "Alice",
      postType: "POST",
      title: "",
      content: "Unauthorized",
      category: "Tech",
      ideaStage: "NONE",
      visibility: "PUBLIC",
      likesCount: 0,
      commentsCount: 0,
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
});

test("Private users vs publicProfiles: PII isolated, publicProfiles queryable", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = pastDate(5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      bio: "Maker & builder",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Bob cannot read or update Alice's private PII doc
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({ bio: "Hacked", updatedAt: pastDate() })
  );

  // Public profile has no PII and is queryable with visibility == PUBLIC
  await assertSucceeds(
    aliceDb.collection("publicProfiles").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      headline: "Product Designer",
      bio: "Sharing new product ideas",
      visibility: "PUBLIC",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    bobDb.collection("publicProfiles").where("visibility", "==", "PUBLIC").get()
  );
  // Unfiltered publicProfiles list fails
  await assertFails(bobDb.collection("publicProfiles").get());
  // Bob cannot overwrite Alice's publicProfile
  await assertFails(
    bobDb.collection("publicProfiles").doc(ALICE_UID).update({
      headline: "Hijacked",
      updatedAt: pastDate(),
    })
  );
});

test("Posts & Ideas: create, filter query, edit, reject ghost/id/future timestamp", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = pastDate(10000);

  // Valid IDEA payload (matches Kotlin PostRepository)
  await assertSucceeds(
    aliceDb.collection("posts").doc("idea_1").set({
      userId: ALICE_UID,
      authorName: "Alice",
      postType: "IDEA",
      title: "Solar Campus Mesh",
      content: "Low-power solar mesh nodes for neighborhood alerts and community chat.",
      category: "Tech",
      ideaStage: "SPARK",
      visibility: "PUBLIC",
      likesCount: 0,
      commentsCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject IDEA with empty title
  await assertFails(
    aliceDb.collection("posts").doc("idea_bad_title").set({
      userId: ALICE_UID,
      authorName: "Alice",
      postType: "IDEA",
      title: "",
      content: "Missing title",
      category: "Tech",
      ideaStage: "SPARK",
      visibility: "PUBLIC",
      likesCount: 0,
      commentsCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Reject @DocumentId `id` key in payload & ghost fields & future timestamp
  await assertFails(
    aliceDb.collection("posts").doc("post_with_id").set({
      id: "post_with_id",
      userId: ALICE_UID,
      authorName: "Alice",
      postType: "POST",
      title: "",
      content: "Should fail",
      category: "Life",
      ideaStage: "NONE",
      visibility: "PUBLIC",
      likesCount: 0,
      commentsCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    aliceDb.collection("posts").doc("post_future").set({
      userId: ALICE_UID,
      authorName: "Alice",
      postType: "POST",
      title: "",
      content: "Future post",
      category: "Life",
      ideaStage: "NONE",
      visibility: "PUBLIC",
      likesCount: 0,
      commentsCount: 0,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: ts,
    })
  );

  // Filtered query succeeds; unfiltered query fails
  await assertSucceeds(bobDb.collection("posts").where("visibility", "==", "PUBLIC").get());
  await assertFails(bobDb.collection("posts").get());

  // Author can edit; non-author cannot edit content
  await assertSucceeds(
    aliceDb.collection("posts").doc("idea_1").update({
      ideaStage: "BUILDING",
      updatedAt: pastDate(),
    })
  );
  await assertFails(
    bobDb.collection("posts").doc("idea_1").update({
      title: "Bob stole this idea",
      updatedAt: pastDate(),
    })
  );
});

test("Likes & Comments: atomic batches succeed, unbacked counter updates fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = pastDate(10000);

  await assertSucceeds(
    aliceDb.collection("posts").doc("post_1").set({
      userId: ALICE_UID,
      authorName: "Alice",
      postType: "POST",
      title: "Weekend Build",
      content: "Launching our new neighborhood tool exchange!",
      category: "Community",
      ideaStage: "NONE",
      visibility: "PUBLIC",
      likesCount: 0,
      commentsCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Unbacked likesCount inflation fails
  await assertFails(
    bobDb.collection("posts").doc("post_1").update({
      likesCount: 1,
      updatedAt: pastDate(),
    })
  );

  // Atomic like batch succeeds
  const likeBatch = bobDb.batch();
  likeBatch.set(bobDb.collection("posts").doc("post_1").collection("likes").doc(BOB_UID), {
    userId: BOB_UID,
    postId: "post_1",
    createdAt: pastDate(),
  });
  likeBatch.update(bobDb.collection("posts").doc("post_1"), {
    likesCount: 1,
    updatedAt: pastDate(),
  });
  await assertSucceeds(likeBatch.commit());

  // CollectionGroup likes query for Bob succeeds; querying Alice's likes as Bob fails
  await assertSucceeds(bobDb.collectionGroup("likes").where("userId", "==", BOB_UID).get());
  await assertFails(bobDb.collectionGroup("likes").where("userId", "==", ALICE_UID).get());

  // Atomic unlike batch succeeds
  const unlikeBatch = bobDb.batch();
  unlikeBatch.delete(bobDb.collection("posts").doc("post_1").collection("likes").doc(BOB_UID));
  unlikeBatch.update(bobDb.collection("posts").doc("post_1"), {
    likesCount: 0,
    updatedAt: pastDate(),
  });
  await assertSucceeds(unlikeBatch.commit());

  // Unbacked comment counter inflation fails
  await assertFails(
    bobDb.collection("posts").doc("post_1").update({
      commentsCount: 1,
      lastCommentId: "fake_comment",
      updatedAt: pastDate(),
    })
  );

  // Atomic comment batch succeeds
  const commentBatch = bobDb.batch();
  commentBatch.set(bobDb.collection("posts").doc("post_1").collection("comments").doc("c_1"), {
    postId: "post_1",
    userId: BOB_UID,
    authorName: "Bob",
    text: "Love this idea! Count me in.",
    visibility: "PUBLIC",
    createdAt: pastDate(),
  });
  commentBatch.update(bobDb.collection("posts").doc("post_1"), {
    commentsCount: 1,
    lastCommentId: "c_1",
    updatedAt: pastDate(),
  });
  await assertSucceeds(commentBatch.commit());

  // Filtered comments query succeeds
  await assertSucceeds(
    aliceDb
      .collection("posts")
      .doc("post_1")
      .collection("comments")
      .where("visibility", "==", "PUBLIC")
      .get()
  );
});

test("ChatRooms & Messages: public lounges, private chats, and atomic message batches", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const ts = pastDate(10000);

  // Create public lounge
  await assertSucceeds(
    aliceDb.collection("chatRooms").doc("room_public").set({
      name: "Founders & Makers",
      topic: "Ideas",
      description: "Pitch and brainstorm live with the community",
      visibility: "PUBLIC",
      createdBy: ALICE_UID,
      memberUids: [ALICE_UID],
      lastMessageText: "",
      lastMessageSenderName: "",
      messageCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Create private 1-on-1 chat between Alice and Bob
  await assertSucceeds(
    aliceDb.collection("chatRooms").doc("room_private").set({
      name: "Alice & Bob",
      topic: "Direct",
      description: "Direct messages",
      visibility: "PRIVATE",
      createdBy: ALICE_UID,
      memberUids: [ALICE_UID, BOB_UID],
      lastMessageText: "",
      lastMessageSenderName: "",
      messageCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Public lounge query & private member query succeed
  await assertSucceeds(charlieDb.collection("chatRooms").where("visibility", "==", "PUBLIC").get());
  await assertSucceeds(
    bobDb.collection("chatRooms").where("memberUids", "array-contains", BOB_UID).get()
  );
  // Charlie cannot read Alice & Bob's private chat or list its messages
  await assertFails(charlieDb.collection("chatRooms").doc("room_private").get());
  await assertFails(
    charlieDb.collection("chatRooms").doc("room_private").collection("messages").get()
  );
  await assertFails(
    charlieDb
      .collection("chatRooms")
      .doc("room_private")
      .collection("messages")
      .where("roomMemberUids", "array-contains", ALICE_UID)
      .get()
  );

  // Bob sends message in private chat atomically
  const msgBatch = bobDb.batch();
  msgBatch.set(
    bobDb.collection("chatRooms").doc("room_private").collection("messages").doc("msg_1"),
    {
      roomId: "room_private",
      userId: BOB_UID,
      senderName: "Bob",
      text: "Hey Alice, ready to prototype?",
      roomVisibility: "PRIVATE",
      roomMemberUids: [ALICE_UID, BOB_UID],
      createdAt: pastDate(),
    }
  );
  msgBatch.update(bobDb.collection("chatRooms").doc("room_private"), {
    lastMessageText: "Hey Alice, ready to prototype?",
    lastMessageSenderName: "Bob",
    lastMessageId: "msg_1",
    messageCount: 1,
    updatedAt: pastDate(),
  });
  await assertSucceeds(msgBatch.commit());

  // Alice can query messages in private chat using array-contains
  await assertSucceeds(
    aliceDb
      .collection("chatRooms")
      .doc("room_private")
      .collection("messages")
      .where("roomMemberUids", "array-contains", ALICE_UID)
      .get()
  );

  // Charlie cannot spoof a message into private chat
  await assertFails(
    charlieDb
      .collection("chatRooms")
      .doc("room_private")
      .collection("messages")
      .doc("msg_2")
      .set({
        roomId: "room_private",
        userId: CHARLIE_UID,
        senderName: "Charlie",
        text: "Intruder!",
        roomVisibility: "PRIVATE",
        roomMemberUids: [ALICE_UID, BOB_UID],
        createdAt: pastDate(),
      })
  );
});

test("Artisans: guest public read & guest create, filtered query, owner write/update/delete, reject spoofing & cross-user", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = pastDate(10000);

  // Unauthenticated unfiltered list rejected; unauthenticated spoofing Alice's UID rejected
  await assertFails(unauthDb.collection("artisans").get());
  await assertFails(
    unauthDb.collection("artisans").doc("artisan_spoof").set({
      userId: ALICE_UID,
      name: "Spoofed Crafts",
      skill: "Woodworking",
      location: "Austin, TX",
      phone: "+1 512 555 0100",
      bio: "Unauthorized owner spoof",
      visibility: "PUBLIC",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Guest (unauthenticated) user CAN create a valid PUBLIC artisan with userId == "guest"
  await assertSucceeds(
    unauthDb.collection("artisans").doc("artisan_guest").set({
      userId: "guest",
      name: "Kano Looms",
      skill: "Weaving",
      location: "Kano, NG",
      phone: "+234 801 234 5678",
      bio: "Handwoven textiles",
      visibility: "PUBLIC",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Guest cannot inject ghost fields or update/delete guest listing
  await assertFails(
    unauthDb.collection("artisans").doc("artisan_guest_ghost").set({
      userId: "guest",
      name: "Ghost",
      skill: "Tailor",
      location: "Lagos",
      phone: "+234 800 000 0001",
      bio: "",
      isVerified: true,
      visibility: "PUBLIC",
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    unauthDb.collection("artisans").doc("artisan_guest").update({
      phone: "+1 555 000 0000",
      updatedAt: pastDate(),
    })
  );
  await assertFails(unauthDb.collection("artisans").doc("artisan_guest").delete());
  await assertFails(aliceDb.collection("artisans").doc("artisan_guest").delete());

  // Valid authenticated create payload (matches Kotlin SocialRepository.createArtisan)
  await assertSucceeds(
    aliceDb.collection("artisans").doc("artisan_1").set({
      userId: ALICE_UID,
      name: "Alice Crafts",
      skill: "Woodworking",
      location: "Austin, TX",
      phone: "+1 512 555 0100",
      bio: "Custom oak furniture",
      visibility: "PUBLIC",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Guest (unauthenticated) user CAN read public artisans via filtered query, CANNOT update or delete
  await assertSucceeds(unauthDb.collection("artisans").where("visibility", "==", "PUBLIC").get());
  await assertSucceeds(unauthDb.collection("artisans").doc("artisan_1").get());
  await assertFails(
    unauthDb.collection("artisans").doc("artisan_1").update({
      phone: "+1 555 000 0000",
      updatedAt: pastDate(),
    })
  );
  await assertFails(unauthDb.collection("artisans").doc("artisan_1").delete());

  // Reject missing required skill/location/phone or @DocumentId `id` key
  await assertFails(
    aliceDb.collection("artisans").doc("artisan_bad_phone").set({
      userId: ALICE_UID,
      name: "Alice",
      skill: "Tailor",
      location: "Kano",
      phone: "1",
      bio: "",
      visibility: "PUBLIC",
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertFails(
    aliceDb.collection("artisans").doc("artisan_with_id").set({
      id: "artisan_with_id",
      userId: ALICE_UID,
      name: "Alice",
      skill: "Tailor",
      location: "Kano",
      phone: "+234 800 000 0000",
      bio: "",
      visibility: "PUBLIC",
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Filtered query succeeds; unfiltered query fails
  await assertSucceeds(bobDb.collection("artisans").where("visibility", "==", "PUBLIC").get());
  await assertFails(bobDb.collection("artisans").get());

  // Owner can update skill, location, phone; non-owner cannot update or delete
  await assertSucceeds(
    aliceDb.collection("artisans").doc("artisan_1").update({
      skill: "Custom Cabinetry",
      location: "Round Rock, TX",
      phone: "+1 512 555 0199",
      updatedAt: pastDate(),
    })
  );
  await assertFails(
    bobDb.collection("artisans").doc("artisan_1").update({
      phone: "+1 555 999 9999",
      updatedAt: pastDate(),
    })
  );
  await assertFails(bobDb.collection("artisans").doc("artisan_1").delete());

  // Owner can delete
  await assertSucceeds(aliceDb.collection("artisans").doc("artisan_1").delete());
});

