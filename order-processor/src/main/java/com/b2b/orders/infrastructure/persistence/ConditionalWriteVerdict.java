package com.b2b.orders.infrastructure.persistence;

/** What the stored document says about an event whose conditional write did not apply. */
enum ConditionalWriteVerdict { STALE, VERSION_CONFLICT, SAME_EVENT }
