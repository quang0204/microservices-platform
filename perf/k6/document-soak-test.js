import http from 'k6/http';
import { check, sleep } from 'k6';
import { uuidv4 } from 'https://jslib.k6.io/k6-utils/1.4.0/index.js';

// Gate 3 — Staging Soak Test (mặc định 2 giờ; chỉnh qua -e SOAK_DURATION=4h -e SOAK_VUS=15)
// Chạy: k6 run -e GATEWAY_URL=https://gateway.staging.lps.vn -e MAKER_JWT=<token> -e SOAK_DURATION=2h perf/k6/document-soak-test.js
const SOAK_DURATION = __ENV.SOAK_DURATION || '2h';
const SOAK_VUS = Number(__ENV.SOAK_VUS || 10);
const BASE_URL = __ENV.GATEWAY_URL || 'http://localhost:8081';
const MAKER_JWT = __ENV.MAKER_JWT || '';

export const options = {
  scenarios: {
    staging_soak: {
      executor: 'constant-vus',
      vus: SOAK_VUS,
      duration: SOAK_DURATION,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.005'],
    http_req_duration: ['p(95)<1500', 'p(99)<3000'],
  },
};

export default function () {
  const idemKey = `soak-${uuidv4()}`;
  const isInsurance = __ITER % 2 === 0;
  const body = isInsurance
    ? {
        documentTypeCode: 'INSURANCE_CONTRACT',
        businessRefId: `SOAK-INS-${__VU}-${__ITER}`,
        ownerUserId: `soak-cust-${__VU}`,
        payload: {
          customerType: __ITER % 4 === 0 ? 'CORPORATE' : 'INDIVIDUAL',
          customerTier: __ITER % 3 === 0 ? 'VIP' : 'STANDARD',
          productCode: 'LIFE_CARE',
          sumAssured: 1200000000,
          annualPremium: 24000000,
          effectiveDate: '2026-12-21',
          expiryDate: '2027-12-21',
          customer: { fullName: `Khách hàng Soak ${__VU}`, idNumber: '001090001234', taxCode: '0102345678' },
          beneficiaries: [{ full_name: 'Người thụ hưởng', relationship: 'Vợ', share_percent: '100%' }],
          benefits: [{ name: 'Sinh mệnh', limit: '1.2 tỷ VNĐ', waiting_period: '0 ngày' }],
        },
      }
    : {
        documentTypeCode: 'MARGIN_CONTRACT',
        businessRefId: `SOAK-MRG-${__VU}-${__ITER}`,
        ownerUserId: `soak-cust-${__VU}`,
        payload: {
          customerName: `Khách hàng Ký quỹ Soak ${__VU}`,
          creditLimit: 2000000000,
        },
      };

  const res = http.post(`${BASE_URL}/api/v1/documents/generate`, JSON.stringify(body), {
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${MAKER_JWT}`,
      'X-Request-Id': uuidv4(),
      'Idempotency-Key': idemKey,
    },
  });

  check(res, {
    'accepted 202': (r) => r.status === 202,
    'has documentId': (r) => r.json('result.documentId') !== undefined,
  });

  // Giữ nhịp tải thực tế để theo dõi memory/GC/connection pool/Kafka lag trong 2-4h
  sleep(3);
}
