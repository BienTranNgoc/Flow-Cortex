package com.flowcortex.asset.application;

import java.util.UUID;

/**
 * A direct upload's row was written over a file that is still pending: the file is confirmed after the commit.
 * Published in the insert transaction, so a refused or rolled-back insert confirms nothing and a committed one is
 * never forgotten.
 */
public record LibraryFileKept(UUID assetId) {
}
