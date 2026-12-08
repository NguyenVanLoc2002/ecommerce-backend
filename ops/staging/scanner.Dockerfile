FROM alpine:3.23
RUN apk add --no-cache clamav clamav-daemon freshclam && install -d -o clamav -g clamav /var/lib/clamav /run/clamav
USER clamav
