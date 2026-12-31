#!/bin/sh
set -e

if [ -f /etc/letsencrypt/live/ebee.lk/fullchain.pem ]; then
    echo "SSL certificates found — starting with HTTPS"
    cp /etc/nginx/nginx.https.conf /etc/nginx/conf.d/default.conf
    # Added only once its certificate exists, so a missing one cannot stop the other sites.
    if [ -f /etc/letsencrypt/live/admin.ebee.lk/fullchain.pem ]; then
        cp /etc/nginx/nginx.admin.conf /etc/nginx/conf.d/admin.conf
    else
        echo "No certificate for admin.ebee.lk — the admin app is not being served"
        rm -f /etc/nginx/conf.d/admin.conf
    fi
    if [ -f /etc/letsencrypt/live/buy.ebee.lk/fullchain.pem ]; then
        cp /etc/nginx/nginx.shop.conf /etc/nginx/conf.d/shop.conf
    else
        echo "No certificate for buy.ebee.lk — the shop is not being served"
        rm -f /etc/nginx/conf.d/shop.conf
    fi
    if [ -f /etc/letsencrypt/live/agent.ebee.lk/fullchain.pem ]; then
        cp /etc/nginx/nginx.agent.conf /etc/nginx/conf.d/agent.conf
    else
        echo "No certificate for agent.ebee.lk — the agents' app is not being served"
        rm -f /etc/nginx/conf.d/agent.conf
    fi

    if [ -f /etc/letsencrypt/live/rajananthlaw.com/fullchain.pem ]; then
        cp /etc/nginx/nginx.rajananthlaw.conf /etc/nginx/conf.d/rajananthlaw.conf
    else
        echo "No certificate for rajananthlaw.com — serving HTTP only (run certbot to enable HTTPS)"
        cp /etc/nginx/nginx.rajananthlaw.http.conf /etc/nginx/conf.d/rajananthlaw.conf
    fi
else
    echo "No SSL certificates found — starting HTTP-only (run certbot to enable HTTPS)"
    cp /etc/nginx/nginx.http.conf /etc/nginx/conf.d/default.conf
fi

exec nginx -g 'daemon off;'
