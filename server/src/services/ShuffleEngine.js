/**
 * Smart Shuffle Engine for MUSEEK+.
 * Guarantees FULL-PLAYLIST coverage (never truncated to 100 items)
 * and prioritizes tracks with the fewest user plays.
 */
export class ShuffleEngine {
  /**
   * Unbiased Fisher-Yates shuffle in-place on a copy.
   */
  static fisherYates(items, rng = Math.random) {
    const arr = [...items];
    for (let i = arr.length - 1; i > 0; i--) {
      const j = Math.floor(rng() * (i + 1));
      [arr[i], arr[j]] = [arr[j], arr[i]];
    }
    return arr;
  }

  /**
   * Least-Played Tier Shuffle:
   * Groups ALL tracks across the entire playlist by user_play_count ascending (0, 1, 2, ...),
   * performs unbiased Fisher-Yates shuffle inside every bucket, and flattens.
   * Ensures every unplayed track (0 plays) is played before 1-play tracks, etc.,
   * uniformly across the whole playlist regardless of size (5,000+ / 50,000+ tracks).
   */
  static shuffleLeastPlayedTier(items, { excludeTrackId = null, rng = Math.random } = {}) {
    if (!Array.isArray(items) || items.length === 0) return [];

    let starter = null;
    const buckets = new Map();

    for (const item of items) {
      const id = item.track_id ?? item.id;
      if (excludeTrackId && id === excludeTrackId && !starter) {
        starter = item;
        continue;
      }
      const count = Math.max(0, Number(item.user_play_count ?? 0) || 0);
      if (!buckets.has(count)) buckets.set(count, []);
      buckets.get(count).push(item);
    }

    const sortedCounts = [...buckets.keys()].sort((a, b) => a - b);
    const result = starter ? [starter] : [];
    for (const count of sortedCounts) {
      const shuffledBucket = ShuffleEngine.fisherYates(buckets.get(count), rng);
      for (const item of shuffledBucket) {
        result.push(item);
      }
    }
    return result;
  }

  /**
   * Weighted Least-Played Permutation (Efraimidis-Spirakis):
   * Assigns weight w_i = 1 / (1 + playCount)^exponent and key = u_i^(1 / w_i).
   * Sorting descending yields a weighted random permutation without replacement across ALL tracks.
   */
  static shuffleLeastPlayedWeighted(items, { excludeTrackId = null, exponent = 2, rng = Math.random } = {}) {
    if (!Array.isArray(items) || items.length === 0) return [];

    let starter = null;
    const scored = [];

    for (const item of items) {
      const id = item.track_id ?? item.id;
      if (excludeTrackId && id === excludeTrackId && !starter) {
        starter = item;
        continue;
      }
      const playCount = Math.max(0, Number(item.user_play_count ?? 0) || 0);
      const weight = 1 / Math.pow(1 + playCount, exponent);
      const u = Math.max(1e-12, Math.min(1 - 1e-12, rng()));
      const key = Math.pow(u, 1 / weight);
      scored.push({ item, key });
    }

    scored.sort((a, b) => b.key - a.key);
    const result = starter ? [starter] : [];
    for (const entry of scored) result.push(entry.item);
    return result;
  }

  /**
   * Pure full-playlist Fisher-Yates (no 100-item limit).
   */
  static shufflePureRandom(items, { excludeTrackId = null, rng = Math.random } = {}) {
    if (!Array.isArray(items) || items.length === 0) return [];
    let starter = null;
    const rest = [];
    for (const item of items) {
      const id = item.track_id ?? item.id;
      if (excludeTrackId && id === excludeTrackId && !starter) {
        starter = item;
      } else {
        rest.push(item);
      }
    }
    const shuffled = ShuffleEngine.fisherYates(rest, rng);
    return starter ? [starter, ...shuffled] : shuffled;
  }

  /**
   * Unified entry point dispatching by mode.
   */
  static shuffle(items, { mode = 'least_played_tier', excludeTrackId = null, rng = Math.random } = {}) {
    if (mode === 'least_played_weighted') {
      return ShuffleEngine.shuffleLeastPlayedWeighted(items, { excludeTrackId, rng });
    }
    if (mode === 'pure_random') {
      return ShuffleEngine.shufflePureRandom(items, { excludeTrackId, rng });
    }
    return ShuffleEngine.shuffleLeastPlayedTier(items, { excludeTrackId, rng });
  }
}
