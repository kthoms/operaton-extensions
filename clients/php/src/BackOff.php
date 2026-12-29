<?php

// Copyright 2026 the Operaton Extensions contributors
// SPDX-License-Identifier: Apache-2.0

declare(strict_types=1);

namespace Kthoms\Operaton\ExternalTaskClient;

/**
 * Exponential back-off between failed polls of the engine.
 *
 * The delay after the n-th consecutive error is `min(initial * factor^(n-1), maximum)`, randomised
 * by `+/- jitter` (a fraction). A successful poll resets the sequence. All values are seconds.
 */
final class BackOff
{
    public function __construct(
        public readonly float $initial = 1.0,
        public readonly float $factor = 2.0,
        public readonly float $maximum = 60.0,
        public readonly float $jitter = 0.1,
    ) {
        if ($initial <= 0 || $maximum < $initial) {
            throw new ConfigurationException('back-off needs 0 < initial <= maximum');
        }
        if ($factor < 1) {
            throw new ConfigurationException('back-off factor must be >= 1');
        }
        if ($jitter < 0 || $jitter >= 1) {
            throw new ConfigurationException('back-off jitter must be in [0, 1)');
        }
    }

    /** Delay in seconds after `$consecutiveErrors` (>= 1) failed polls in a row. */
    public function delay(int $consecutiveErrors): float
    {
        $base = min($this->initial * ($this->factor ** max($consecutiveErrors - 1, 0)), $this->maximum);
        if ($this->jitter > 0) {
            $base *= 1 + $this->jitter * (mt_rand(-1_000_000, 1_000_000) / 1_000_000);
        }

        return max($base, 0.0);
    }
}
