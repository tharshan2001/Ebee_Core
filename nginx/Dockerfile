FROM nginx:alpine

COPY security-headers.conf /etc/nginx/security-headers.conf
COPY nginx.https.conf /etc/nginx/nginx.https.conf
COPY nginx.http.conf /etc/nginx/nginx.http.conf
COPY nginx.admin.conf /etc/nginx/nginx.admin.conf
COPY nginx.shop.conf /etc/nginx/nginx.shop.conf
COPY nginx.agent.conf /etc/nginx/nginx.agent.conf
COPY nginx.rajananthlaw.conf /etc/nginx/nginx.rajananthlaw.conf
COPY nginx.rajananthlaw.http.conf /etc/nginx/nginx.rajananthlaw.http.conf
COPY entrypoint.sh /entrypoint.sh

RUN chmod +x /entrypoint.sh

ENTRYPOINT ["/entrypoint.sh"]
