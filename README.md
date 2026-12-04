# DBEngine

A relational database engine written from scratch in Java, to learn how databases work inside: storage, indexing, SQL, transactions and networking. The design follows PostgreSQL. No database libraries are used.

## Status

**Phase 1, storage**, is in progress. Working and tested so far:

- **Disk:** fixed-size 4 KB pages, one file per table (`DiskManager`, `StorageManager`)
- **Buffer pool:** in-memory page cache with LRU eviction, pin counts, dirty write-back, and read/write page guards that unpin automatically
- **Pages:** PostgreSQL-style slotted pages (header, line pointers, items), with CRC32C checksums verified on every read
- **Rows:** schemas, typed values (INT, BIGINT, BOOLEAN, VARCHAR, NULL) and an on-disk row format with an MVCC-ready header and a null bitmap

## Roadmap

| Phase | Topic | Contents |
|---|---|---|
| 1 | Storage | pages, buffer pool, row format, heap files, catalog |
| 2 | Indexing | B+tree (Lehman–Yao), range scans, unique constraints |
| 3 | SQL | lexer and parser, analyzer, Volcano-style executor, rule-based planner, REPL |
| 4 | Transactions | write-ahead log, crash recovery, MVCC snapshots, locks, VACUUM |
| 5 | Network | TCP server, PostgreSQL wire protocol (so `psql` can connect) |
| 6 | Extras | cost-based optimizer, prepared statements, replication |

## Layout

```
app/src/main/java/db/
  storage/disk     files and page I/O
  storage/buffer   buffer pool, replacer, page guards
  storage/page     page layout and checksums
  access/tuple     schemas, rows and their byte format
  exception        engine exceptions
  util             data structures
```

## Build and test

Requires JDK 17 or newer; the Gradle wrapper downloads everything else.

```
./gradlew test
```

## References

- Alex Petrov, *Database Internals*
- CMU 15-445 Database Systems
- PostgreSQL documentation and source code
