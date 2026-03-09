# PetiteDB

PetiteDB is a lightweight relational database engine implemented in Java.  
The project builds core database infrastructure from scratch, demonstrating how modern database systems manage storage, concurrency, logging, and crash recovery.

The goal of the project is to understand and implement the internal architecture behind relational database systems such as PostgreSQL, MySQL, and SQLite.

---

## Overview

Database systems rely on several tightly integrated subsystems to safely and efficiently store data. PetiteDB implements many of these components including:

- Disk storage management
- Buffer pool management
- Transaction processing
- Concurrency control
- Write-ahead logging (WAL)
- Crash recovery
- Index-based record retrieval

Each subsystem mirrors the architecture used in production database engines, but in a simplified form designed for educational exploration.

---

## Architecture

PetiteDB is organized into modular components that correspond to major layers of a database system.

```
petitedb
├── file
│   ├── FileMgr
│   ├── Page
│   └── BlockId
│
├── buffer
│   ├── Buffer
│   └── BufferMgr
│
├── log
│   └── LogMgr
│
├── tx
│   ├── Transaction
│   ├── concurrency
│   │   └── LockTable
│   └── recovery
│
├── record
│   └── RecordPage
│
└── index
    └── StaticHashIndex
```

### Storage Layer

The storage layer provides a block-based abstraction for interacting with disk.

Responsibilities include:

- Reading and writing fixed-size disk blocks
- Managing pages in memory
- Converting between byte-level storage and typed values

Key components:

- **FileMgr** – manages database files and disk I/O  
- **Page** – in-memory representation of a disk block  
- **BlockId** – uniquely identifies a block within a file  

---

### Buffer Manager

The buffer manager maintains a **buffer pool** that caches disk pages in memory to reduce disk I/O.

Features:

- Page pinning and unpinning
- Buffer allocation
- Buffer replacement when memory is full
- Coordination with transactions and logging

Key components:

- **Buffer** – represents a cached page
- **BufferMgr** – manages the buffer pool and page eviction

---

### Transaction Management

Transactions provide safe concurrent access to the database.

PetiteDB supports:

- Multi-transaction execution
- Transaction commit and rollback
- Coordination with logging and buffer management

Key component:

- **Transaction** – represents a running database transaction

---

### Concurrency Control

To maintain **isolation** between transactions, the system implements a locking mechanism.

This prevents conflicting operations such as two transactions writing to the same record simultaneously.

Key component:

- **LockTable** – manages shared and exclusive locks

---

### Write-Ahead Logging (WAL)

PetiteDB uses **write-ahead logging** to guarantee durability.

Before any change is written to disk:

1. The modification is recorded in the log
2. The log record is flushed to disk
3. The data page can then be written

This ensures the database can recover from crashes.

Key component:

- **LogMgr** – manages the append-only log file

---

### Crash Recovery

If the system crashes, the recovery system uses the log to restore the database to a consistent state.

Recovery operations include:

- Redoing committed updates
- Undoing incomplete transactions

This process ensures the **ACID durability and atomicity guarantees**.

---

### Indexing

Indexes provide faster record lookup compared to full table scans.

PetiteDB includes:

- **Static hash indexing** for efficient key-based access

Key component:

- **StaticHashIndex**

---

## Key Database Concepts Implemented

This project implements several core database systems concepts:

- Page-based storage
- Buffer pool management
- Write-ahead logging (WAL)
- Transaction lifecycle management
- Concurrency control with locking
- Crash recovery
- Index-based access methods

These are the same fundamental building blocks used in production database systems.

---

## Technologies

- **Java**
- **Maven** for dependency management and builds
- **JUnit** for testing

---

## Running the Project

To compile the project:

```bash
mvn compile
```

To run tests:

```bash
mvn test
```

---
