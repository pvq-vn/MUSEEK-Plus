import test from 'node:test';
import assert from 'node:assert/strict';
import { ShuffleEngine } from '../src/services/ShuffleEngine.js';

test('ShuffleEngine.shuffleLeastPlayedTier handles 10,000 tracks without 100-item truncation and prioritizes lowest play counts', () => {
  const items = [];
  for (let i = 0; i < 10000; i++) {
    items.push({
      track_id: `t_${i}`,
      user_play_count: i % 5, // 2000 tracks each for counts 0, 1, 2, 3, 4
      position: i
    });
  }

  const shuffled = ShuffleEngine.shuffleLeastPlayedTier(items);
  assert.equal(shuffled.length, 10000, 'Must preserve all 10,000 tracks');

  // Verify strict tier ordering: all 0s before 1s, all 1s before 2s, etc.
  let maxSeen = 0;
  for (const item of shuffled) {
    assert.ok(item.user_play_count >= maxSeen, `Play count dropped from ${maxSeen} to ${item.user_play_count}`);
    maxSeen = item.user_play_count;
  }

  // Verify items from deep inside playlist (index > 5000) appear in the first 100 shuffled 0-play items
  const first100 = shuffled.slice(0, 100);
  const deepItemsInFirst100 = first100.filter((item) => item.position > 5000).length;
  assert.ok(deepItemsInFirst100 > 15, `Expected deep items (>5000) to appear uniformly in first 100, got ${deepItemsInFirst100}`);
});

test('ShuffleEngine.shuffleLeastPlayedWeighted favors low-play tracks across entire 6,000-track playlist', () => {
  const items = [];
  for (let i = 0; i < 6000; i++) {
    items.push({
      track_id: `w_${i}`,
      user_play_count: i < 3000 ? 0 : 15,
      position: i
    });
  }

  const shuffled = ShuffleEngine.shuffleLeastPlayedWeighted(items);
  assert.equal(shuffled.length, 6000);
  const first500ZeroPlays = shuffled.slice(0, 500).filter((t) => t.user_play_count === 0).length;
  assert.ok(first500ZeroPlays > 470, `Expected 0-play tracks to dominate early positions, got ${first500ZeroPlays}/500`);
});

test('ShuffleEngine places excludeTrackId at index 0', () => {
  const items = [
    { track_id: 'a', user_play_count: 5 },
    { track_id: 'b', user_play_count: 0 },
    { track_id: 'c', user_play_count: 2 }
  ];
  const shuffled = ShuffleEngine.shuffleLeastPlayedTier(items, { excludeTrackId: 'a' });
  assert.equal(shuffled[0].track_id, 'a');
  assert.equal(shuffled[1].track_id, 'b');
  assert.equal(shuffled[2].track_id, 'c');
});
