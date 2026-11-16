# Static, ~12 MB image for MikroTik RouterOS containers (x86_64 CHR).
FROM golang:1.24-alpine AS build
WORKDIR /src
COPY go.mod ./
COPY . .
ARG VERSION=dev
ARG VERSION_CODE=0
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags "-s -w -X main.version=${VERSION} -X main.versionCode=${VERSION_CODE}" -o /out/abrak-server ./cmd/abrak-server

FROM scratch
COPY --from=build /etc/ssl/certs/ca-certificates.crt /etc/ssl/certs/ca-certificates.crt
COPY --from=build /out/abrak-server /abrak-server
ENV ABRAK_DATA=/data ABRAK_LISTEN=:8443
VOLUME /data
EXPOSE 8443 3478/udp 49160-49200/udp
ENTRYPOINT ["/abrak-server"]
