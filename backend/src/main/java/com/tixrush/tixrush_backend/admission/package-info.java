/**
 * Admission module: the waiting room in front of high-demand sales.
 *
 * <p>Belongs here: the {@code queue_entries} table, joining a queue and polling its status, admitting customers in
 * batches, and issuing, validating and consuming hashed admission tokens. Boundary: admission controls who may
 * attempt a reservation and when, but it never allocates stock or creates reservations; a valid admission is a
 * precondition checked by the {@code reservation} module, which remains the allocation authority.
 */
package com.tixrush.tixrush_backend.admission;
