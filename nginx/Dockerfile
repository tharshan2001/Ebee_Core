FROM nginx:alpine

COPY nginx.https.conf /etc/nginx/nginx.https.conf
COPY nginx.http.conf /etc/nginx/nginx.http.conf
COPY nginx.admin.conf /etc/nginx/nginx.admin.conf
COPY nginx.shop.conf /etc/nginx/nginx.shop.conf
COPY entrypoint.sh /entrypoint.sh

RUN chmod +x /entrypoint.sh

ENTRYPOINT ["/entrypoint.sh"]
