// Kiểm thử tải phần catalog công khai (chỉ đọc, không tạo đơn).
// k6 run tests/load/catalog.js
// k6 run -e BASE_URL=http://localhost:8080 -e VUS=50 -e DURATION=30s tests/load/catalog.js
// Chỉ chạy trên máy local hoặc môi trường thử, không chạy vào server thật.
import http from 'k6/http'
import { check, sleep } from 'k6'

const base = __ENV.BASE_URL || 'http://localhost:8080'

export const options = {
  vus: Number(__ENV.VUS || 50),
  duration: __ENV.DURATION || '30s',
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<500'],
  },
}

const day = (n) => new Date(Date.now() + n * 86400000).toISOString().slice(0, 10)

export default function () {
  const list = http.get(`${base}/api/v1/hotels?page=0&size=10`, { tags: { name: 'hotels' } })
  check(list, { 'danh sách khách sạn 200': (r) => r.status === 200 })
  const hotels = list.status === 200 ? list.json('data.items') : []
  if (hotels.length > 0) {
    const hotel = hotels[Math.floor(Math.random() * hotels.length)]
    const types = http.get(
      `${base}/api/v1/hotels/${hotel.id}/room-types?checkIn=${day(30)}&checkOut=${day(32)}&guests=2&rooms=1`,
      { tags: { name: 'room-types' } },
    )
    check(types, { 'phòng trống 200': (r) => r.status === 200 })
  }
  sleep(1)
}
