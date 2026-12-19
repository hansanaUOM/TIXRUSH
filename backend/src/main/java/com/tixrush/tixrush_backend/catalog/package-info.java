/**
 * Catalog module: what is for sale.
 *
 * <p>Belongs here: events with ticket categories and flash sales with sale products, their organiser-owned draft,
 * publish and cancel lifecycle, sale-window and pricing validation, and the public browsing API. Boundary: catalog
 * defines quantities and prices while a sale is a draft, but it never changes available, held or sold stock. On
 * publish it asks the {@code inventory} module (through its application service) to create inventory pools; from then
 * on stock is owned by {@code inventory}.
 */
package com.tixrush.tixrush_backend.catalog;
