import http from "k6/http";
import { check } from "k6";
import { Counter } from "k6/metrics";

const baseUrl = __ENV.BASE_URL || "http://localhost:8080";
const attempts = Number(__ENV.ATTEMPTS || "10");
const expectedSuccesses = Number(__ENV.EXPECTED_SUCCESSES || "1");
const successfulBookings = new Counter("successful_bookings");
const inventoryConflicts = new Counter("inventory_conflicts");
const inventoryBusy = new Counter("inventory_busy");
const serverErrors = new Counter("server_errors");

function required(name) {
  const value = __ENV[name];
  if (!value) {
    throw new Error(`Set ${name} before running the booking hold concurrency test.`);
  }
  return value;
}

// AUTH_TOKENS (comma separated) gives each VU its own guest; AUTH_TOKEN is shared by every VU.
const tokens = (__ENV.AUTH_TOKENS || required("AUTH_TOKEN")).split(",").filter(Boolean);

function uuid() {
  return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === "x" ? r : (r & 0x3) | 0x8).toString(16);
  });
}

export const options = {
  scenarios: {
    // BURST=true starts every attempt in the same instant against one room type, which is what the
    // hold-admission lock is for; otherwise attempts are spread over the VUs as before.
    concurrent_booking_attempts: __ENV.BURST === "true"
      ? { executor: "per-vu-iterations", vus: attempts, iterations: 1, maxDuration: "30s" }
      : { executor: "shared-iterations", vus: attempts, iterations: attempts, maxDuration: "30s" },
  },
  thresholds: {
    successful_bookings: [`count<=${expectedSuccesses}`],
    server_errors: ["count==0"],
  },
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max"],
};

export default function () {
  const checkInDate = required("CHECK_IN_DATE");
  const checkOutDate = required("CHECK_OUT_DATE");
  const roomTypeId = required("ROOM_TYPE_ID");
  const token = tokens[(__VU - 1) % tokens.length];

  const payload = {
    idempotencyKey: uuid(),
    hotelId: required("HOTEL_ID"),
    hotelName: __ENV.HOTEL_NAME || "Concurrency Test Hotel",
    checkInDate,
    checkOutDate,
    adults: Number(__ENV.ADULTS || "1"),
    children: Number(__ENV.CHILDREN || "0"),
    contactName: `Load User ${__VU}`,
    contactEmail: `load-user-${__VU}@example.invalid`,
    contactPhone: "0900000000",
    specialRequests: "booking hold concurrency test",
    acceptedCancellationPolicyVersion: __ENV.POLICY_VERSION || "STANDARD_24H_V1",
    items: [
      {
        roomTypeId,
        roomTypeName: __ENV.ROOM_TYPE_NAME || "Concurrency Test Room",
        checkInDate,
        checkOutDate,
        quantity: Number(__ENV.ROOM_QUANTITY || "1"),
        unitPrice: Number(__ENV.UNIT_PRICE || "1000000"),
        guestName: `Load User ${__VU}`,
      },
    ],
  };

  const response = http.post(`${baseUrl}/api/bookings`, JSON.stringify(payload), {
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${token}` },
    tags: { scenario: "booking-hold-concurrency" },
  });

  if (response.status === 201) successfulBookings.add(1);
  else if (response.status === 409) inventoryConflicts.add(1);
  else if (response.status === 429) inventoryBusy.add(1);
  else if (response.status >= 500) serverErrors.add(1);
  if (response.status !== 201 && response.status !== 409 && response.status !== 429) {
    console.log(`VU=${__VU}, unexpected status=${response.status}`);
  }

  check(response, {
    "created, sold out or busy; never a server error": (res) => [201, 409, 429].includes(res.status),
    "busy answers say when to retry": (res) => res.status !== 429 || res.headers["Retry-After"] !== undefined,
  });
}
