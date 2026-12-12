package net.kztmc.sodiumrust.particle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * Sparse, segmented index from stable native particle IDs to Java render objects.
 *
 * IDs are globally allocated and monotonically increasing. A two-level page
 * index lets consecutive IDs resolve through array accesses rather than a
 * per-particle hash-table probe, while the segment map keeps large ID gaps
 * sparse. All operations run on the Minecraft client thread.
 */
final class LongParticleMap {
    private static final int PAGE_SHIFT = 8;
    static final int PAGE_SIZE = 1 << PAGE_SHIFT;
    private static final int PAGE_MASK = PAGE_SIZE - 1;

    // A segment contains 256 pages (65,536 particle IDs).
    private static final int SEGMENT_PAGE_SHIFT = 8;
    private static final int SEGMENT_PAGE_SIZE = 1 << SEGMENT_PAGE_SHIFT;
    private static final int SEGMENT_PAGE_MASK = SEGMENT_PAGE_SIZE - 1;

    private final Map<Long, Segment> segments = new HashMap<>();
    private final ArrayList<Page> activePages = new ArrayList<>();

    private int size;
    private long cachedSegmentKey = -1L;
    private Segment cachedSegment;
    private long cachedPageIndex = -1L;
    private Page cachedPage;

    int size() {
        return size;
    }

    boolean containsKey(long key) {
        return get(key) != null;
    }

    RustManagedParticle get(long key) {
        if (key <= 0L) return null;

        long pageIndex = key >>> PAGE_SHIFT;
        Page page;
        if (cachedPageIndex == pageIndex) {
            page = cachedPage;
        } else {
            long segmentKey = pageIndex >>> SEGMENT_PAGE_SHIFT;
            Segment segment = segmentForLookup(segmentKey);
            page = segment == null ? null : segment.pages[(int) (pageIndex & SEGMENT_PAGE_MASK)];
            cachedPageIndex = pageIndex;
            cachedPage = page;
        }

        return page == null ? null : page.values[(int) (key & PAGE_MASK)];
    }

    void put(long key, RustManagedParticle value) {
        if (key <= 0L) {
            throw new IllegalArgumentException("Particle IDs must be positive.");
        }
        if (value == null) {
            throw new IllegalArgumentException("Particle value must not be null.");
        }

        long pageIndex = key >>> PAGE_SHIFT;
        long segmentKey = pageIndex >>> SEGMENT_PAGE_SHIFT;
        int segmentPageIndex = (int) (pageIndex & SEGMENT_PAGE_MASK);
        int particleIndex = (int) (key & PAGE_MASK);

        Segment segment = segmentForLookup(segmentKey);
        if (segment == null) {
            segment = new Segment();
            segments.put(segmentKey, segment);
            cachedSegmentKey = segmentKey;
            cachedSegment = segment;
        }

        Page page = segment.pages[segmentPageIndex];
        if (page == null) {
            page = new Page(segmentKey, segmentPageIndex);
            segment.pages[segmentPageIndex] = page;
            segment.pageCount++;
            page.activeIndex = activePages.size();
            activePages.add(page);
        }

        cachedPageIndex = pageIndex;
        cachedPage = page;

        RustManagedParticle existing = page.values[particleIndex];
        if (existing != null) {
            page.values[particleIndex] = value;
            return;
        }

        page.values[particleIndex] = value;
        page.size++;
        size++;
    }

    int activePageCount() {
        return activePages.size();
    }

    Page activePageAt(int index) {
        return activePages.get(index);
    }

    RustManagedParticle valueAt(Page page, int particleIndex) {
        return page.values[particleIndex];
    }

    boolean remove(long key) {
        if (key <= 0L) return false;

        long pageIndex = key >>> PAGE_SHIFT;
        long segmentKey = pageIndex >>> SEGMENT_PAGE_SHIFT;
        Segment segment = segmentForLookup(segmentKey);
        if (segment == null) return false;

        Page page = segment.pages[(int) (pageIndex & SEGMENT_PAGE_MASK)];
        if (page == null) return false;

        int particleIndex = (int) (key & PAGE_MASK);
        if (page.values[particleIndex] == null) return false;

        removeAt(page, particleIndex);
        return true;
    }

    void removeAt(Page page, int particleIndex) {
        RustManagedParticle existing = page.values[particleIndex];
        if (existing == null) return;

        page.values[particleIndex] = null;
        page.size--;
        size--;

        if (page.size != 0) return;

        if (cachedPage == page) {
            cachedPageIndex = -1L;
            cachedPage = null;
        }

        Segment segment = segments.get(page.segmentKey);
        if (segment != null && segment.pages[page.segmentPageIndex] == page) {
            segment.pages[page.segmentPageIndex] = null;
            segment.pageCount--;
            if (segment.pageCount == 0) {
                segments.remove(page.segmentKey);
                if (cachedSegmentKey == page.segmentKey) {
                    cachedSegmentKey = -1L;
                    cachedSegment = null;
                }
            }
        }

        int lastIndex = activePages.size() - 1;
        Page lastPage = activePages.remove(lastIndex);
        if (page.activeIndex != lastIndex) {
            activePages.set(page.activeIndex, lastPage);
            lastPage.activeIndex = page.activeIndex;
        }
    }

    void clear() {
        segments.clear();
        activePages.clear();
        size = 0;
        cachedSegmentKey = -1L;
        cachedSegment = null;
        cachedPageIndex = -1L;
        cachedPage = null;
    }

    private Segment segmentForLookup(long segmentKey) {
        if (cachedSegmentKey == segmentKey) return cachedSegment;

        Segment segment = segments.get(segmentKey);
        cachedSegmentKey = segmentKey;
        cachedSegment = segment;
        return segment;
    }

    static final class Page {
        private final long segmentKey;
        private final int segmentPageIndex;
        private final RustManagedParticle[] values = new RustManagedParticle[PAGE_SIZE];
        private int size;
        private int activeIndex;

        private Page(long segmentKey, int segmentPageIndex) {
            this.segmentKey = segmentKey;
            this.segmentPageIndex = segmentPageIndex;
        }
    }

    private static final class Segment {
        private final Page[] pages = new Page[SEGMENT_PAGE_SIZE];
        private int pageCount;
    }
}
