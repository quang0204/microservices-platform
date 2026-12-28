# Gotenberg 8 với bộ font chuẩn tiếng Việt (Times New Roman / Liberation / Noto Serif) cho hợp đồng ngân hàng
FROM gotenberg/gotenberg:8

USER root

# Cài thêm font Unicode tiếng Việt dự phòng (Liberation Serif/Sans, Noto) và chuẩn bị thư mục mount Times New Roman bản quyền
RUN apt-get update && apt-get install -y --no-install-recommends \
        fonts-liberation \
        fonts-dejavu-core \
        fonts-noto-core \
    && mkdir -p /usr/local/share/fonts/bank-vn \
    && fc-cache -fv \
    && rm -rf /var/lib/apt/lists/*

# Khi triển khai staging/production, mount bộ font Windows (times.ttf, timesbd.ttf, timesi.ttf, timesbi.ttf)
# vào /usr/local/share/fonts/bank-vn hoặc COPY vào image nội bộ rồi chạy fc-cache -fv.
USER gotenberg
