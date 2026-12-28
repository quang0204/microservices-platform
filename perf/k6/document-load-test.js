import http from 'k6/http';
import { check, sleep } from 'k6';
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js';

// Phase 8B: k6 Load/Stress/Spike script cho Banking Document Generation Platform (chạy qua API Gateway)
// Cách chạy: k6 run -e GATEWAY_URL=https://gateway.staging.lps.vn -e MAKER_JWT=<token> perf/k6/document-load-test.js
export const options = {
  scenarios: {
    baseline: {
      executor: 'constant-vus',
      vus: 3,
      duration: '1m',
      startTime: '0s',
    },
    normal_load: {
      executor: 'ramping-vus',
      startVUs: 5,
      stages: [
        { duration: '1m', target: 25 },
        { duration: '2m', target: 25 },
        { duration: '30s', target: 0 },
      ],
      startTime: '1m',
    },
    spike_test: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '15s', target: 80 },
        { duration: '45s', target: 80 },
        { duration: '15s', target: 0 },
      ],
      startTime: '4m30s',
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<1500', 'p(99)<3000'],
  },
};

const BASE_URL = __ENV.GATEWAY_URL || 'http://localhost:8081';
const MAKER_JWT = __ENV.MAKER_JWT || '';

export default function () {
  const idemKey = `k6-${uuidv4()}`;
  const payload = JSON.stringify({
    documentTypeCode: 'INSURANCE_CONTRACT',
    businessRefId: `REF-K6-${__VU}-${__ITER}`,
    ownerUserId: `cust-k6-${__VU}`,
    payload: {
      customerType: __ITER % 2 === 0 ? 'INDIVIDUAL' : 'CORPORATE',
      customerTier: __ITER % 3 === 0 ? 'VIP' : 'STANDARD',
      productCode: 'LIFE_CARE',
      sumAssured: 1500000000,
      annualPremium: 25000000,
      effectiveDate: '2026-12-21',
      expiryDate: '2027-12-21',
      customer: { fullName: `Khách hàng Load ${__VU}`, idNumber: '001090001234', taxCode: '0102345678' },
      beneficiaries: [{ full_name: 'Người thụ hưởng A', relationship: 'Vợ', share_percent: '100%' }],
      benefits: [{ name: 'Bảo vệ sinh mệnh', limit: '1.5 tỷ VNĐ', waiting_period: '0 ngày' }],
    },
  });

  const res = http.post(`${BASE_URL}/api/v1/documents/generate`, payload, {
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${MAKER_JWT}`,
      'X-Request-Id': uuidv4(),
      'Idempotency-Key': idemKey,
    },
  });

  check(res, {
    'generate accepted (202)': (r) => r.status === 202,
    'has documentId': (r) => r.json('result.documentId') !== undefined,
  });
  sleep(1);
}
