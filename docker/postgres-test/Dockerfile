# The base is pinned to the exact image that created the test volume. Another libc (such as the Debian
# based pgvector image) sorts text differently and would corrupt the existing text indexes.
FROM postgres:18-alpine@sha256:96d56f7f57c6aacd1fcb908bc83b345ec5f83231ee486dd66a1baadce274db88 AS pgvector
RUN apk add --no-cache --root /ext --initdb --no-scripts \
        --repositories-file /etc/apk/repositories --keys-dir /etc/apk/keys postgresql-pgvector \
    && mkdir /out \
    && find /ext -path '*postgresql18*' \( -name 'vector.so' -o -name 'vector.control' -o -name 'vector--*.sql' \) \
        -exec cp {} /out/ \; \
    && test -f /out/vector.so && test -f /out/vector.control

FROM postgres:18-alpine@sha256:96d56f7f57c6aacd1fcb908bc83b345ec5f83231ee486dd66a1baadce274db88
COPY --from=pgvector /out/vector.so /usr/local/lib/postgresql/
COPY --from=pgvector /out/vector.control /out/vector--*.sql /usr/local/share/postgresql/extension/
