import http from "k6/http";
import { sleep } from "k6";
import exec from "k6/execution";
import { Counter, Trend } from "k6/metrics";

// Guest journeys through the gateway: search -> hotel detail -> reviews -> availability -> booking -> pay at hotel.
// docker/load-test.py prepares the data, runs this script and checks the databases afterwards.

function required(name) {
  const value = __ENV[name];
  if (!value) {
    throw new Error(`Set ${name} before running the mixed load test (see docker/load-test.py).`);
  }
  return value;
}

const baseUrl = __ENV.BASE_URL || "http://localhost:8080";
const vus = Number(__ENV.VUS || "50");
const warmupSeconds = Number(__ENV.WARMUP_SECONDS || "30");
const steadySeconds = Number(__ENV.STEADY_SECONDS || "180");
const thinkMin = Number(__ENV.THINK_MIN_SECONDS || "0.5");
const thinkMax = Number(__ENV.THINK_MAX_SECONDS || "1.5");
// Shares of all journeys: BOOKING_SHARE ends in a booking, CHECK_SHARE stops after the availability check,
// the rest only browse.
const bookingShare = Number(__ENV.BOOKING_SHARE || "0.2");
const checkShare = Number(__ENV.CHECK_SHARE || "0.4");
const reviewShare = Number(__ENV.REVIEW_SHARE || "0.5");
const unitPrice = Number(__ENV.UNIT_PRICE || "1000000");

const tokens = required("AUTH_TOKENS").split(",").filter(Boolean);
const cityIds = required("CITY_IDS").split(",").filter(Boolean);
const rooms = required("ROOMS").split(",").filter(Boolean).map((pair) => {
  const [hotelId, roomTypeId] = pair.split(":");
  return { hotelId, roomTypeId };
});
const arrivals = required("ARRIVALS").split(",").filter(Boolean);
if (tokens.length < vus) {
  throw new Error(`AUTH_TOKENS has ${tokens.length} accounts for ${vus} virtual users; each one needs its own.`);
}

const endpoints = ["search", "detail", "reviews", "availability", "booking", "payment"];
const latency = {};
for (const name of endpoints) latency[name] = new Trend(`latency_${name}`, true);
const latencyAll = new Trend("latency_all", true);
const steadyRequests = new Counter("steady_requests");
const technicalErrors = new Counter("technical_errors");
const errorsTimeout = new Counter("errors_timeout");
const errors5xx = new Counter("errors_5xx");
const errors4xx = new Counter("errors_4xx");
const conflicts409 = new Counter("conflicts_409");
const busy429 = new Counter("busy_429");
// Counted over the whole run, warm-up included, because the database keeps those bookings too.
const bookingsAcknowledged = new Counter("bookings_acknowledged");

export const options = {
  scenarios: {
    mixed: {
      executor: "constant-vus",
      vus,
      duration: `${warmupSeconds + steadySeconds}s`,
      gracefulStop: "35s",
    },
  },
  summaryTrendStats: ["avg", "med", "p(95)", "p(99)", "max", "count"],
};

const pick = (list) => list[Math.floor(Math.random() * list.length)];
const think = () => sleep(thinkMin + Math.random() * (thinkMax - thinkMin));
const elapsedSeconds = () => (Date.now() - exec.scenario.startTime) / 1000;
const finished = () => elapsedSeconds() >= warmupSeconds + steadySeconds;

function uuid() {
  return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === "x" ? r : (r & 0x3) | 0x8).toString(16);
  });
}

function nextDay(date) {
  const day = new Date(`${date}T00:00:00Z`);
  day.setUTCDate(day.getUTCDate() + 1);
  return day.toISOString().slice(0, 10);
}

function send(endpoint, method, path, body, token) {
  const headers = {};
  if (body) headers["Content-Type"] = "application/json";
  if (token) headers.Authorization = `Bearer ${token}`;
  const startedAt = elapsedSeconds();
  const response = http.request(method, `${baseUrl}${path}`, body ? JSON.stringify(body) : null, {
    headers,
    timeout: "30s",
    tags: { endpoint, name: endpoint },
  });

  const status = response.status;
  // Only a booking may be refused for lack of rooms; the same status elsewhere is a fault.
  const refused = endpoint === "booking" && (status === 409 || status === 429);
  const succeeded = status >= 200 && status < 300;
  if (!succeeded && !refused) {
    console.warn(`${endpoint}: unexpected status ${status} ${response.error_code || ""}`);
  }
  if (startedAt >= warmupSeconds && startedAt < warmupSeconds + steadySeconds) {
    steadyRequests.add(1);
    latencyAll.add(response.timings.duration);
    latency[endpoint].add(response.timings.duration);
    if (refused) {
      (status === 409 ? conflicts409 : busy429).add(1);
    } else if (!succeeded) {
      technicalErrors.add(1);
      if (status === 0) errorsTimeout.add(1);
      else if (status >= 500) errors5xx.add(1);
      else errors4xx.add(1);
    }
  }
  return succeeded ? response : null;
}

function roomIsAvailable(room, arrival, departure) {
  const response = send("availability", "GET",
    `/api/v1/availability/check?roomTypeId=${room.roomTypeId}&checkIn=${arrival}&checkOut=${departure}&quantity=1`);
  return response !== null && response.json("available") === true;
}

function book(token, room, arrival, departure) {
  const account = exec.vu.idInTest;
  const created = send("booking", "POST", "/api/bookings", {
    idempotencyKey: uuid(),
    hotelId: room.hotelId,
    checkInDate: arrival,
    checkOutDate: departure,
    adults: 2,
    children: 0,
    contactName: `Load User ${account}`,
    contactEmail: `load-user-${account}@loadtest.invalid`,
    contactPhone: "0900000000",
    specialRequests: "mixed load test",
    acceptedCancellationPolicyVersion: "STANDARD_24H_V1",
    items: [{ roomTypeId: room.roomTypeId, checkInDate: arrival, checkOutDate: departure, quantity: 1, unitPrice }],
  }, token);
  if (!created) return null;
  bookingsAcknowledged.add(1);
  return created.json("id");
}

export default function () {
  const token = tokens[(exec.vu.idInTest - 1) % tokens.length];
  // Without this every virtual user would search in the same instant and stay in step.
  if (exec.vu.iterationInScenario === 0) sleep(Math.random() * thinkMax * 2);

  const arrival = pick(arrivals);
  const departure = nextDay(arrival);
  const search = send("search", "GET",
    `/api/hotel/hotels/offers/page?cityId=${pick(cityIds)}&checkIn=${arrival}&checkOut=${departure}&rooms=1&adults=2&children=0&page=0&size=20&sort=DEFAULT`);
  if (finished()) return;
  think();

  const found = search ? search.json("content") : [];
  if (found && found.length > 0) {
    const hotelId = pick(found).hotel.id;
    send("detail", "GET", `/api/hotel/hotels/${hotelId}`);
    if (finished()) return;
    if (Math.random() < reviewShare) {
      send("reviews", "GET", `/api/v1/reviews/hotel/${hotelId}?page=0&size=10`);
      if (finished()) return;
    }
    think();
  }

  const intent = Math.random();
  if (intent >= bookingShare + checkShare) return;
  const room = pick(rooms);
  const available = roomIsAvailable(room, arrival, departure);
  if (finished()) return;
  think();
  if (intent >= bookingShare || !available || finished()) return;

  const bookingId = book(token, room, arrival, departure);
  if (!bookingId || finished()) return;
  think();
  if (finished()) return;
  send("payment", "POST", "/api/payments", { bookingId, method: "HOTEL", amount: unitPrice }, token);
  think();
}
