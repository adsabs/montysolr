/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.solr.search;

import org.apache.commons.lang3.NotImplementedException;
import org.apache.lucene.index.*;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;
import org.apache.solr.common.SolrException;
import org.apache.solr.common.SolrException.ErrorCode;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.common.util.SimpleOrderedMap;
import org.apache.solr.metrics.SolrMetricsContext;
import org.apache.solr.schema.*;
import org.apache.solr.util.IOFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.util.*;
import java.util.Map.Entry;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Implementation of a cache for second order operations. This cache will first
 * construct a mapping from identifiers to lucene ids. Next, it will read all
 * values from a document field and build in-memory data structure that can be
 * used to tell what documents are related.
 * <p>
 * For the time being, we read whole index into memory to create a citation
 * network, but this implementation should also be capable of holding only
 * partial (the most accessed) citation network in memory. However, the initial
 * mapping (value&lt;-&gt;lucene id) will always be constructed in its entirety.
 */
public class CitationLRUCache<K, V> extends SolrCacheBase implements CitationCache<K, V> {
    private static final Logger log = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

    /*
     * An instance of this class will be shared across multiple instances of an
     * LRUCache at the same time. Make sure everything is thread safe.
     */
    private static class CumulativeStats {
        AtomicLong lookups = new AtomicLong();
        AtomicLong hits = new AtomicLong();
        AtomicLong inserts = new AtomicLong();
        AtomicLong evictions = new AtomicLong();
    }

    private CumulativeStats stats;

    // per instance stats. The synchronization used for the map will also be
    // used for updating these statistics (and hence they are not AtomicLongs
    private long lookups;
    private long hits;
    private long inserts;
    private long evictions;

    private long warmupTime = 0;
    private String description = "Citation LRU Cache";

    // the main objects
    private LinkedHashMap<K, V> relationships;
    private String[] referenceFields;
    private String[] citationFields;
    private String[] identifierFields = null;

    private int sourceReaderHashCode = 0;

    // If we detect that you are mixing int and text fields
    // we'll treat all values (mappings) as text values
    private boolean treatIdentifiersAsText = false;

    private boolean incremental = false;
    private boolean reuseCache;
    private boolean loadCache = false;
    private boolean dumpCache = false;

    private int maxDocid;
    private int sourceMaxDoc;
    private List<Object> sourceLeafReaderKeys = Collections.emptyList();
    private boolean hasUnresolvedRelationships;
    private boolean loadedFromDisk;
    private boolean hasIndexSnapshot;
    private boolean incrementalReuseSafe;

    @SuppressWarnings({"unchecked", "rawtypes"})
    public Object init(Map args, Object persistence, CacheRegenerator regenerator) {
        super.init(args, regenerator);

        identifierFields = ((String) args.get("identifierFields")).split(",");
        assert (identifierFields != null && identifierFields.length > 0);

        incremental = "true".equals(args.get("incremental"));
        reuseCache = "true".equals(args.get("reuseCache"));
        loadCache = "true".equals(args.get("loadDumpedCache"));
        dumpCache = "true".equals(args.get("dumpCache"));

        citationFields = new String[0];
        referenceFields = new String[0];

        if (args.containsKey("referenceFields") && ((String) args.get("referenceFields")).trim().length() > 0) {
            referenceFields = ((String) args.get("referenceFields")).split(",");
        }
        if (args.containsKey("citationFields") && ((String) args.get("citationFields")).trim().length() > 0) {
            citationFields = ((String) args.get("citationFields")).split(",");
        }

        Float sizeInPercent = null;

        String str = (String) args.get("size");
        if (str != null && str.endsWith("%")) {
            str = str.substring(0, str.length() - 1);
            sizeInPercent = Integer.parseInt(str) / 100f;
        }

        final int limit = str == null ? 1024 : Integer.parseInt(str);
        str = (String) args.get("initialSize");

        final int initialSize = Math.min(str == null ? 1024 : Integer.parseInt(str), limit);
        description = generateDescription(limit, initialSize);

        relationships = new RelationshipLinkedHashMap<K, V>(initialSize, 0.75f, true, limit, sizeInPercent);

        if (persistence == null) {
            // must be the first time a cache of this type is being created
            persistence = new CumulativeStats();
        }

        stats = (CumulativeStats) persistence;
        return persistence;
    }

    /**
     * @return Returns the description of this cache.
     */
    private String generateDescription(int limit, int initialSize) {
        String description = "CitationLRU Cache(maxSize=" + limit + ", initialSize=" + initialSize;
        if (isAutowarmingOn()) {
            description += ", " + getAutowarmDescription();
        }
        description += ')';
        return description;
    }

    public int size() {
        synchronized (relationships) {
            return relationships.size();
        }
    }

    public boolean treatsIdentifiersAsText() {
        return treatIdentifiersAsText;
    }

    public V put(K key, V value) {
        // System.out.println("put(" + key + "," + value+")");
        synchronized (relationships) {
            if (getState() == State.LIVE) {
                stats.inserts.incrementAndGet();
            }

            // increment local inserts regardless of state???
            // it does make it more consistent with the current size...
            inserts++;
            if (value instanceof Integer && (Integer) value > maxDocid)
                maxDocid = (Integer) value;
            return relationships.put(key, value);
        }
    }

    public V get(K key) {
        synchronized (relationships) {
            V val = relationships.get(key);
            if (getState() == State.LIVE) {
                // only increment lookups and hits if we are live.
                lookups++;
                stats.lookups.incrementAndGet();
                if (val != null) {
                    hits++;
                    stats.hits.incrementAndGet();
                }
            }
            return val;
        }
    }

    @Override
    public V remove(K k) {
        return null;
    }

    @Override
    public V computeIfAbsent(K k, IOFunction<? super K, ? extends V> ioFunction) throws IOException {
        return null;
    }

    /*
     * This method should be used only for very specific purposes of dumping the
     * citation cache (or accessing all elements of the cache). Access to the map is
     * not synchronized, but you are iterating over a copy of data - so yo cannot
     * change it
     *
     * The first comes references, the second are citations
     */
    public Iterator<int[][]> getCitationGraph() {
        return ((RelationshipLinkedHashMap<K, V>) relationships).getRelationshipsIterator();
    }

    public int getCitationsIteratorSize() {
        synchronized (relationships) {
            return ((RelationshipLinkedHashMap<K, V>) relationships).relationshipsDataSize();
        }
    }

    public void insertCitation(int sourceDocid, int targetDocid) {
        ((CitationLRUCache<K, V>.RelationshipLinkedHashMap<K, V>) relationships).addCitation(sourceDocid, targetDocid);
    }

    public void insertReference(int sourceDocid, int targetDocid) {
        ((CitationLRUCache<K, V>.RelationshipLinkedHashMap<K, V>) relationships).addReference(sourceDocid, targetDocid);
    }

    public int[] getCitations(K key) {
        synchronized (relationships) {
            V val = relationships.get(key);
            if (val == null)
                return null;

            RelationshipLinkedHashMap<K, V> relMap = (RelationshipLinkedHashMap<K, V>) relationships;
            int[] values = relMap.getCitations((Integer) val);

            if (getState() == State.LIVE) {
                // only increment lookups and hits if we are live.
                lookups++;
                stats.lookups.incrementAndGet();
                if (values != null && values.length > 0) {
                    hits++;
                    stats.hits.incrementAndGet();
                }
            }

            if (values != null && values.length == 0)
                return null;
            return values;
        }
    }

    /*
     * This is a helper method allowing you to retrieve what we have directly using
     * lucene docid
     */
    public int[] getCitations(int docid) {
        synchronized (relationships) {
            RelationshipLinkedHashMap<K, V> relMap = (RelationshipLinkedHashMap<K, V>) relationships;
            int[] values = relMap.getCitations(docid);

            if (getState() == State.LIVE) {
                // only increment lookups and hits if we are live.
                lookups++;
                stats.lookups.incrementAndGet();
                if (values != null && values.length > 0) {
                    hits++;
                    stats.hits.incrementAndGet();
                }
            }

            if (values != null && values.length == 0)
                return null;
            return values;
        }
    }

    public int[] getReferences(K key) {
        synchronized (relationships) {
            V val = relationships.get(key);
            if (val == null)
                return null;

            RelationshipLinkedHashMap<K, V> relMap = (RelationshipLinkedHashMap<K, V>) relationships;
            int[] values = relMap.getReferences((Integer) val);

            if (getState() == State.LIVE) {
                // only increment lookups and hits if we are live.
                lookups++;
                stats.lookups.incrementAndGet();
                if (values != null && values.length > 0) {
                    hits++;
                    stats.hits.incrementAndGet();
                }
            }

            // For compatibility with pre-existing citation cache code
            if (values != null && values.length == 0)
                return null;
            return values;
        }
    }

    /*
     * This is a helper method allowing you to retrieve what we have directly using
     * lucene docid
     */
    public int[] getReferences(int docid) {
        synchronized (relationships) {
            RelationshipLinkedHashMap<K, V> relMap = (RelationshipLinkedHashMap<K, V>) relationships;
            int[] values = relMap.getReferences(docid);

            if (getState() == State.LIVE) {
                // only increment lookups and hits if we are live.
                lookups++;
                stats.lookups.incrementAndGet();
                if (values != null && values.length > 0) {
                    hits++;
                    stats.hits.incrementAndGet();
                }
            }

            if (values != null && values.length == 0)
                return null;
            return values;
        }
    }

    public void clear() {
        synchronized (relationships) {
            relationships.clear();
        }
    }

    private boolean isWarming = false;

    private boolean purgeCache;

    public boolean isWarmingOrWarmed() {
        return isWarming;
    }

    public void warm(SolrIndexSearcher searcher, SolrCache<K, V> old) {

        long warmingStartTime = System.nanoTime();
        hasIndexSnapshot = false;
        incrementalReuseSafe = false;
        if (isAutowarmingOn()) {
            isWarming = true;

            boolean buildMe = true;

            if (loadCache && getCacheStorageDir(searcher) != null) {
                CitationCacheReaderWriter ccrw = getCitationCacheReaderWriter(searcher);
                if (CitationCacheReaderWriter.getCacheGeneration(getCacheStorageDir(searcher)) == CitationCacheReaderWriter.getIndexGeneration(searcher)) {
                    log.info("Trying to load persisted cache " + name());
                    try {
                        ccrw.load(this);
                        loadedFromDisk = true;
                        hasIndexSnapshot = true;
                        buildMe = false;
                        log.info("Warming cache done " + name() + " (# entries:" + relationships.size() + "): " + searcher);
                    } catch (IOException e) {
                        log.error("Failed loading persisted cache " + name(), e);
                    }
                } else {
                    log.info("Will not load the cache {} current index generation differs; dump:{} != index:{}",
                            name(), CitationCacheReaderWriter.getCacheGeneration(getCacheStorageDir(searcher)), CitationCacheReaderWriter.getIndexGeneration(searcher));
                }
            }

            if (buildMe) {
                try {
                    log.info("Building cache (" + name() + "): " + searcher);
                    if (this.incremental) {
                        warmIncrementally(searcher, old);
                    } else {
                        warmRebuildEverything(searcher, old);
                    }
                    log.info("Warming cache " + name() + " done (# entries:" + relationships.size() + "): " + searcher);
                } catch (IOException e) {
                    throw new SolrException(ErrorCode.SERVER_ERROR, "Failed to generate initial IDMapping", e);
                }
            }

            rememberSourceReader(searcher);

            if (dumpCache && buildMe && getCitationCacheReaderWriter(searcher) != null) {
                try {
                    persistCitationCache(searcher);
                } catch (IOException e) {
                    throw new SolrException(ErrorCode.SERVER_ERROR, "Failed to generate initial IDMapping", e);
                }
            }
        }


        warmupTime = TimeUnit.MILLISECONDS.convert(System.nanoTime() - warmingStartTime, TimeUnit.NANOSECONDS);
    }
    private void rememberSourceReader(SolrIndexSearcher searcher) {
        sourceReaderHashCode = searcher.hashCode();
        sourceMaxDoc = searcher.maxDoc();
        if (!hasIndexSnapshot) {
            sourceLeafReaderKeys = Collections.emptyList();
            return;
        }
        List<LeafReaderContext> leaves = searcher.getIndexReader().leaves();
        List<Object> keys = new ArrayList<>(leaves.size());
        for (LeafReaderContext leaf : leaves) {
            IndexReader.CacheHelper helper = leaf.reader().getReaderCacheHelper();
            keys.add(helper == null ? null : helper.getKey());
        }
        sourceLeafReaderKeys = keys;
    }


    // Optional disk persistence must not prevent in-memory warming when assertions are disabled.
    private File getCacheStorageDir(SolrIndexSearcher searcher) {
        try {
            File f = new File(searcher.getCore().getResourceLoader().getConfigDir());
            if (!f.exists() || !f.isDirectory() || !f.canWrite()) {
                return null;
            }
            return f;
        } catch (Exception e) {
            return null;
        }
    }

    private CitationCacheReaderWriter getCitationCacheReaderWriter(SolrIndexSearcher searcher) {
        File confDir = getCacheStorageDir(searcher);
        if (confDir == null)
            return null;
        return new CitationCacheReaderWriter(confDir);
    }

    private void persistCitationCache(SolrIndexSearcher searcher) throws IOException {

        CitationCacheReaderWriter ccrw = getCitationCacheReaderWriter(searcher);
        ccrw.persist(this, CitationCacheReaderWriter.getIndexGeneration(searcher));
        log.info("Persisted {} into {}", name(), ccrw.getTargetDir());
    }


    private void warmRebuildEverything(SolrIndexSearcher searcher, SolrCache<K, V> old) throws IOException {
        hasUnresolvedRelationships = false;


        List<String> fields = getFields(searcher, this.identifierFields);

        // if (this.referenceFields.length == 0 && this.citationFields.length == 0) {
        // return;
        // }

        // builds the mapping from document ID's to lucene docids
        unInvertedTheDamnThing(searcher, fields, new KVSetter() {
            @Override
            @SuppressWarnings({"unchecked"})
            public void set(int docbase, int docid, Object value) {
                if (treatIdentifiersAsText && value instanceof Integer) {
                    value = Integer.toString((Integer) value);
                }
                put((K) value, (V) (Integer) (docbase + docid));
            }
        });

        if (this.referenceFields.length > 0 || this.citationFields.length > 0) {
            @SuppressWarnings("rawtypes") final RelationshipLinkedHashMap relMap = (RelationshipLinkedHashMap) relationships;
            relMap.initializeCitationCache(searcher.maxDoc()); // TODO: touch only updated fields

            unInvertedTheDamnThing(searcher, getFields(searcher, this.referenceFields), new KVSetter() {
                @Override
                public void set(int docbase, int docid, Object value) {
                    synchronized (relMap) {
                        if (!relMap.containsKey(value)) {
                            hasUnresolvedRelationships = true;
                        }
                        relMap.addReference(docbase + docid, value);
                    }
                }
            });

            unInvertedTheDamnThing(searcher, getFields(searcher, this.citationFields), new KVSetter() {
                @Override
                public void set(int docbase, int docid, Object value) {
                    synchronized (relMap) {
                        if (!relMap.containsKey(value)) {
                            hasUnresolvedRelationships = true;
                        }
                        relMap.addCitation(docbase + docid, value);
                    }
                }
            });

            if (this.citationFields.length == 0 && this.referenceFields.length > 0) {
                relMap.inferCitationsFromReferences();
            } else if (this.citationFields.length > 0 && this.referenceFields.length == 0) {
                relMap.inferReferencesFromCitations();
            }
        }

        hasIndexSnapshot = true;
        incrementalReuseSafe = !hasUnresolvedRelationships;
    }

    private void warmIncrementally(SolrIndexSearcher searcher, SolrCache<K, V> old) throws IOException {
        incrementalReuseSafe = false;
        if (!(old instanceof CitationLRUCache)) {
            warmRebuildEverything(searcher, old);
            return;
        }

        CitationLRUCache<K, V> other = (CitationLRUCache<K, V>) old;
        if (!other.hasIndexSnapshot) {
            if (other.relationships.isEmpty()) {
                warmRebuildEverything(searcher, old);
            } else if (regenerator != null) {
                warmLegacyIncrementally(searcher, other);
            }
            return;
        }
        if (!canReuseIncrementally(searcher, old)) {
            warmRebuildEverything(searcher, old);
            return;
        }
 
        int firstNewDoc = other.sourceMaxDoc;
        List<String> identifierFields = getFields(searcher, this.identifierFields);
        Map<K, V> newIdentifiers = new LinkedHashMap<>(16, 0.75f, true);
        boolean[] duplicateIdentifiers = new boolean[1];
        unInvertedTheDamnThing(searcher, identifierFields, firstNewDoc, new KVSetter() {
            @Override
            @SuppressWarnings("unchecked")
            public void set(int docbase, int docid, Object value) {
                if (treatIdentifiersAsText && value instanceof Integer) {
                    value = Integer.toString((Integer) value);
                }
                K key = (K) value;
                V newDocId = (V) (Integer) (docbase + docid);
                synchronized (other.relationships) {
                    if (other.relationships.containsKey(key)) {
                        duplicateIdentifiers[0] = true;
                    }
                }
                V previousDocId = newIdentifiers.put(key, newDocId);
                if (previousDocId != null && !previousDocId.equals(newDocId)) {
                    duplicateIdentifiers[0] = true;
                }
            }
        });
        if (duplicateIdentifiers[0]) {
            warmRebuildEverything(searcher, old);
            return;
        }

        copyCacheData(other, searcher.maxDoc());
        for (Map.Entry<K, V> entry : newIdentifiers.entrySet()) {
            put(entry.getKey(), entry.getValue());
        }

        if (this.referenceFields.length == 0 && this.citationFields.length == 0) {
            hasIndexSnapshot = true;
            incrementalReuseSafe = true;
            return;
        }

        final RelationshipLinkedHashMap<K, V> relMap =
                (RelationshipLinkedHashMap<K, V>) relationships;
        if (this.referenceFields.length > 0) {
            unInvertedTheDamnThing(searcher, getFields(searcher, this.referenceFields), firstNewDoc,
                    new KVSetter() {
                        @Override
                        public void set(int docbase, int docid, Object value) {
                            int source = docbase + docid;
                            synchronized (relMap) {
                                if (!relMap.containsKey(value)) {
                                    hasUnresolvedRelationships = true;
                                }
                                relMap.addReference(source, value);
                                if (citationFields.length == 0) {
                                    Integer target = (Integer) relMap.get(value);
                                    if (target != null) {
                                        relMap.addCitation(target, source);
                                    }
                                }
                            }
                        }
                    });
        }
        if (this.citationFields.length > 0) {
            unInvertedTheDamnThing(searcher, getFields(searcher, this.citationFields), firstNewDoc,
                    new KVSetter() {
                        @Override
                        public void set(int docbase, int docid, Object value) {
                            int source = docbase + docid;
                            synchronized (relMap) {
                                if (!relMap.containsKey(value)) {
                                    hasUnresolvedRelationships = true;
                                }
                                relMap.addCitation(source, value);
                                if (referenceFields.length == 0) {
                                    Integer target = (Integer) relMap.get(value);
                                    if (target != null) {
                                        relMap.addReference(target, source);
                                    }
                                }
                            }
                        }
                    });
        }
        hasIndexSnapshot = true;
        incrementalReuseSafe = !hasUnresolvedRelationships;
    }

    private void warmLegacyIncrementally(
            SolrIndexSearcher searcher, CitationLRUCache<K, V> other) throws IOException {
        List<String> fields = getFields(searcher, this.identifierFields);
        Bits liveDocs = searcher.getSlowAtomicReader().getLiveDocs();
        if (liveDocs == null) {
            unInvertedTheDamnThing(searcher, fields, new KVSetter() {
                @Override
                @SuppressWarnings("unchecked")
                public void set(int docbase, int docid, Object value) {
                    put((K) value, (V) (Integer) (docbase + docid));
                }
            });
        } else {
            for (V value : other.relationships.values()) {
                int docId = (Integer) value;
                if (docId <= liveDocs.length() && !liveDocs.get(docId)) {
                    // Preserve legacy deletion handling; selected aliases are regenerated below.
                }
            }
        }

        if (isAutowarmingOn()) {
            Object[] keys;
            Object[] values;
            synchronized (other.relationships) {
                int count = autowarm.getWarmCount(other.relationships.size());
                keys = new Object[count];
                values = new Object[count];
                Iterator<Map.Entry<K, V>> entries = other.relationships.entrySet().iterator();
                int skip = other.relationships.size() - count;
                for (int i = 0; i < skip; i++) {
                    entries.next();
                }
                for (int i = 0; i < count; i++) {
                    Map.Entry<K, V> entry = entries.next();
                    keys[i] = entry.getKey();
                    values[i] = entry.getValue();
                }
            }

            for (int i = 0; i < keys.length; i++) {
                try {
                    boolean continueWarming =
                            regenerator.regenerateItem(
                                    searcher, this, other, (K) keys[i], (V) values[i]);
                    if (!continueWarming) {
                        break;
                    }
                } catch (Throwable e) {
                    SolrException.log(
                            log, "Error during auto-warming of key:" + keys[i], e);
                }
            }
        }
    }

    private boolean canReuseIncrementally(SolrIndexSearcher searcher, SolrCache<K, V> old) {
        if (!(old instanceof CitationLRUCache)) {
            return false;
        }
        CitationLRUCache<?, ?> other = (CitationLRUCache<?, ?>) old;
        if (!other.hasIndexSnapshot || !other.incrementalReuseSafe || other.loadedFromDisk
                || other.hasUnresolvedRelationships
                || other.sourceLeafReaderKeys.isEmpty()
                || other.sourceMaxDoc >= searcher.maxDoc()) {
            return false;
        }
        if (searcher.getSlowAtomicReader().getLiveDocs() != null) {
            return false;
        }

        List<LeafReaderContext> leaves = searcher.getIndexReader().leaves();
        if (leaves.size() < other.sourceLeafReaderKeys.size()) {
            return false;
        }
        for (int i = 0; i < other.sourceLeafReaderKeys.size(); i++) {
            Object oldKey = other.sourceLeafReaderKeys.get(i);
            IndexReader.CacheHelper helper = leaves.get(i).reader().getReaderCacheHelper();
            if (oldKey == null || helper == null || helper.getKey() != oldKey) {
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void copyCacheData(CitationLRUCache<K, V> other, int maxDocs) {
        RelationshipLinkedHashMap<K, V> target =
                (RelationshipLinkedHashMap<K, V>) relationships;
        RelationshipLinkedHashMap<K, V> source =
                (RelationshipLinkedHashMap<K, V>) other.relationships;

        synchronized (source) {
            for (Map.Entry<K, V> entry : source.entrySet()) {
                relationships.put(entry.getKey(), entry.getValue());
                if (entry.getValue() instanceof Integer) {
                    maxDocid = Math.max(maxDocid, (Integer) entry.getValue());
                }
            }

            if (referenceFields.length == 0 && citationFields.length == 0) {
                return;
            }
            target.initializeCitationCache(maxDocs);
            int copied = Math.min(maxDocs, source.references.size());
            for (int sourceDoc = 0; sourceDoc < copied; sourceDoc++) {
                ArrayIntList refs = source.references.get(sourceDoc);
                if (refs != null) {
                    for (int i = 0; i < refs.size(); i++) {
                        target.addReference(sourceDoc, refs.get(i));
                    }
                }
                ArrayIntList cits = source.citations.get(sourceDoc);
                if (cits != null) {
                    for (int i = 0; i < cits.size(); i++) {
                        target.addCitation(sourceDoc, cits.get(i));
                    }
                }
            }
        }
    }

    private List<String> getFields(SolrIndexSearcher searcher, String[] listOfFields) {

        List<String> out = new ArrayList<String>();

        IndexSchema schema = searcher.getCore().getLatestSchema();
        if (schema.getUniqueKeyField() == null) {
            throw new SolrException(ErrorCode.FORBIDDEN,
                    "Sorry, your schema is missing unique key and thus you probably have many duplicates. I won't continue");
        }

        for (String f : listOfFields) {
            String fName = f.replace(":sorted", "");
            SchemaField fieldInfo = schema.getField(fName);
            FieldType type = fieldInfo.getType();

            if (type.getNumberType() != null) { // todo:rca -- numeric types have grown since this was conceived...
                synchronized (relationships) {
                    treatIdentifiersAsText = true;
                }
            }

            if (!fieldInfo.stored() && !fieldInfo.hasDocValues()) {
                throw new SolrException(ErrorCode.FORBIDDEN,
                        "The field " + f + " cannot be used to build citation cache!");
            }
            out.add(fName);
        }
        return out;
    }

    @Override
    public void initializeMetrics(SolrMetricsContext solrMetricsContext, String s) {

    }

    @Override
    public SolrMetricsContext getSolrMetricsContext() {
        return null;
    }

    @Override
    public void close() {
        synchronized (relationships) {
            relationships = new RelationshipLinkedHashMap<K, V>(0, 0.75f, true, 0, null);
        }
    }

    @Override
    public int getMaxSize() {
        return 0;
    }

    @Override
    public void setMaxSize(int i) {

    }

    @Override
    public int getMaxRamMB() {
        return 0;
    }

    @Override
    public void setMaxRamMB(int i) {

    }

    /*
     * Reads values from the DocValue and/or FieldCache and calls the setter
     */
    private class Transformer {
        public void process(int docBase, int docid) throws IOException {
            throw new NotImplementedException();
        }
    }

    private class KVSetter {
        @SuppressWarnings({"unchecked"})
        public void set(int docbase, int docid, Object value) {
            throw new NotImplementedException();
        }
    }

    /*
     * Given the set of fields, we'll look inside them and retrieve (into memory)
     * all values
     */
    private void unInvertedTheDamnThing(SolrIndexSearcher searcher, List<String> fields, final KVSetter setter)
            throws IOException {
        unInvertedTheDamnThing(searcher, fields, 0, setter);
    }

    private void unInvertedTheDamnThing(SolrIndexSearcher searcher, List<String> fields,
                                        int firstDoc, final KVSetter setter) throws IOException {

        IndexSchema schema = searcher.getCore().getLatestSchema();
        List<LeafReaderContext> leaves = searcher.getIndexReader().getContext().leaves();

        Bits liveDocs;
        LeafReader lr;
        Transformer transformer;
        for (LeafReaderContext leave : leaves) {
            int docBase = leave.docBase;
            if (docBase + leave.reader().maxDoc() <= firstDoc) {
                continue;
            }
            liveDocs = leave.reader().getLiveDocs();
            lr = leave.reader();
            FieldInfos fInfo = lr.getFieldInfos();
            for (final String field : fields) {

                FieldInfo fi = fInfo.fieldInfo(field);

                if (fi == null) {
                    log.error("Field " + field + " has no schema entry; skipping it!");
                    continue;
                }

                schema.getField(field);
                DocValuesType fType = fi.getDocValuesType();
                if (fType.equals(DocValuesType.NONE)) {
                    continue;
                }
                final LeafReader unReader = lr;

                switch (fType) {
                    case NUMERIC:
                        transformer = new Transformer() {
                            final NumericDocValues dv = unReader.getNumericDocValues(field);

                            @Override
                            public void process(int docBase, int docId) throws IOException {
                                if (dv.advanceExact(docId)) {
                                    int v = (int) dv.longValue();
                                    setter.set(docBase, docId, v);
                                }
                            }
                        };
                        break;
                    case SORTED_NUMERIC:
                        transformer = new Transformer() {
                            final SortedNumericDocValues dv = unReader.getSortedNumericDocValues(field);

                            @Override
                            public void process(int docBase, int docId) throws IOException {
                                dv.advanceExact(docId);
                                int max = dv.docValueCount();
                                int v;
                                for (int i = 0; i < max; i++) {
                                    v = (int) dv.nextValue();
                                    setter.set(docBase, docId, v);
                                }
                            }
                        };
                        break;
                    case SORTED_SET:
                        transformer = new Transformer() {
                            final SortedSetDocValues dv = unReader.getSortedSetDocValues(field);
                            final int errs = 0;

                            @Override
                            public void process(int docBase, int docId) throws IOException {
                                if (errs > 5)
                                    return;
                                if (dv.advanceExact(docId)) {
                                    for (long ord = dv.nextOrd(); ord != SortedSetDocValues.NO_MORE_ORDS; ord = dv.nextOrd()) {
                                        final BytesRef value = dv.lookupOrd(ord);
                                        setter.set(docBase, docId, value.utf8ToString().toLowerCase()); // XXX: even if we apply
                                        // tokenization, doc
                                        // values ignore it
                                    }
                                }
                            }
                        };
                        break;
                    case SORTED:
                        transformer = new Transformer() {
                            final SortedDocValues dv = unReader.getSortedDocValues(field);
                            TermsEnum te;

                            @Override
                            public void process(int docBase, int docId) throws IOException {
                                if (dv.advanceExact(docId)) {
                                    // TODO: Is this the correct value here?
                                    int v = dv.ordValue();
                                    final BytesRef value = dv.lookupOrd(v);
                                    setter.set(docBase, docId, value.utf8ToString().toLowerCase());
                                }
                            }
                        };
                        break;
                    default:
                        throw new IllegalArgumentException("The field " + field + " is of type that cannot be un-inverted");
                }

                int i = 0;
                while (i < lr.maxDoc()) {
                    if (docBase + i < firstDoc) {
                        i++;
                        continue;
                    }
                    if (liveDocs != null && !(i < liveDocs.length() && liveDocs.get(i))) {
                        i++;
                        continue;
                    }
                    transformer.process(docBase, i);
                    i++;
                }
            }

        }
    }

    //////////////////////// SolrInfoMBeans methods //////////////////////

    public String getName() {
        return CitationLRUCache.class.getName();
    }

    public String getDescription() {
        return description;
    }

    public String getSource() {
        return "$URL: http://svn.apache.org/repos/asf/lucene/dev/branches/lucene_solr_4_0/solr/core/src/java/org/apache/solr/search/LRUCache.java $";
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public NamedList getStatistics() {
        NamedList lst = new SimpleOrderedMap();
        synchronized (relationships) {
            lst.add("lookups", lookups);
            lst.add("hits", hits);
            lst.add("hitratio", calcHitRatio(lookups, hits));
            lst.add("inserts", inserts);
            lst.add("evictions", evictions);
            lst.add("size", relationships.size());
        }
        lst.add("warmupTime", warmupTime);

        long clookups = stats.lookups.get();
        long chits = stats.hits.get();
        lst.add("cumulative_lookups", clookups);
        lst.add("cumulative_hits", chits);
        lst.add("cumulative_hitratio", calcHitRatio(clookups, chits));
        lst.add("cumulative_inserts", stats.inserts.get());
        lst.add("cumulative_evictions", stats.evictions.get());

        return lst;
    }

    @Override
    public String toString() {
        return name() + getStatistics().toString();
    }

    @Override
    public int hashCode() {
        return CitationCacheKey.from(
                referenceFields.hashCode(), identifierFields.hashCode(), sourceReaderHashCode);
    }

    public String identifierString() {
        StringBuffer out = new StringBuffer();
        out.append("CitationLRUCache(");
        out.append("idfields:");
        out.append(Arrays.toString(identifierFields));
        if (referenceFields.length > 0) {
            out.append(", valfields:");
            out.append(Arrays.toString(referenceFields));
        }
        out.append(")");
        return out.toString();
    }

    public Iterator<Entry<K, V>> getDictionary() {
        return relationships.entrySet().iterator();
    }

    public static class SimpleRegenerator implements CacheRegenerator {
        @SuppressWarnings({"unchecked", "rawtypes"})
        public boolean regenerateItem(SolrIndexSearcher newSearcher, SolrCache newCache, SolrCache oldCache,
                                      Object oldKey, Object oldVal) throws IOException {

            newCache.put(oldKey, oldVal);
            return true;
        }
    }

    /**
     * Efficient resizable auto-expanding list holding <code>int</code> elements;
     * implemented with arrays.
     */
    private static final class ArrayIntList {

        private int[] elements;
        private int size = 0;

        public ArrayIntList(int initialCapacity) {
            elements = new int[initialCapacity];
        }

        public void add(int elem) {
            if (size == elements.length)
                ensureCapacity(CitationEdgeCapacity.next(size, elements.length));
            elements[size++] = elem;
        }

        public int[] getElements() {
            int[] out = new int[size];
            System.arraycopy(elements, 0, out, 0, size);
            return out;
        }

        public int get(int index) {
            if (index >= size)
                throwIndex(index);
            return elements[index];
        }

        public int size() {
            return size;
        }

        private void ensureCapacity(int newCapacity) {
            int[] newElements = new int[newCapacity];
            System.arraycopy(elements, 0, newElements, 0, size);
            elements = newElements;
        }

        private void throwIndex(int index) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + size);
        }

        public String toString() {
            return Arrays.toString(elements);
        }
    }

    /*
     * The main datastructure holding information about the lucene documents.
     *
     * For speed purposes, the data gets loaded into RAM; we have those pieces
     *
     * - mapping: key -> lucene docid - references: docid -> many other docids -
     * citations: docid -> many other docids
     *
     * Until I implement dynamic loading of data, this cache will always grow to the
     * maxdoc size, so that no evictions happen
     */
    @SuppressWarnings("hiding")
    public class RelationshipLinkedHashMap<K, V> extends LinkedHashMap<K, V> {
        private static final long serialVersionUID = -356203002886265188L;
        int slimit;
        List<ArrayIntList> references;
        List<ArrayIntList> citations;

        public RelationshipLinkedHashMap(int initialSize, float ratio, boolean accessOrder, int limit,
                                         Float sizeInPercent) {
            super(initialSize, ratio, accessOrder);
            slimit = limit;
            references = new ArrayList<ArrayIntList>(0); // just to prevent NPE - normally, is
            citations = new ArrayList<ArrayIntList>(0); // initialized in initializeCitationCache
        }

        @SuppressWarnings("rawtypes")
        @Override
        protected boolean removeEldestEntry(Map.Entry eldest) {
            return false;
            /*
             * if (size() > slimit) { // increment evictions regardless of state. // this
             * doesn't need to be synchronized because it will // only be called in the
             * context of a higher level synchronized block. evictions++;
             * stats.evictions.incrementAndGet(); return true; } return false;
             */
        }

        @Override
        public void clear() {
            super.clear();
            references.clear();
            citations.clear();
        }

        public int[] getReferences(int docid) {
            if (docid < references.size() && references.get(docid) != null) {
                ArrayIntList c = references.get(docid);
                if (c != null)
                    return c.getElements();
            }

            return new int[0];
        }

        public Iterator<int[][]> getRelationshipsIterator() {
            return new CitationDataIterator();
        }

        public int relationshipsDataSize() {
            return citations.size();
        }

        public int[] getCitations(int docid) {
            if (docid < citations.size() && citations.get(docid) != null) {
                ArrayIntList c = citations.get(docid);
                if (c != null)
                    return c.getElements();
            }

            return new int[0];
        }

        public void initializeCitationCache(int maxDocSize) {
            references = new ArrayList<ArrayIntList>(maxDocSize);
            citations = new ArrayList<ArrayIntList>(maxDocSize);

            // i was hoping thi sis not necessary, but set(index, value)
            // throws errors otherwise
            for (int i = 0; i < maxDocSize; i++) {
                references.add(null);
                citations.add(null);
            }

        }

        public void addReference(int sourceDocid, Object value) {
            // System.out.println("addReference(" + sourceDocid + ", " + value + ")");
            if (this.containsKey(value)) {
                addReference(sourceDocid, (Integer) this.get(value));
            } else {
                log.debug("Would like to add reference " + value + " but cannot map it to the lucene id");
            }
        }

        public void addReference(int sourceDocid, Integer targetDocid) {
            _add(references, sourceDocid, targetDocid);
        }

        public void addCitation(int sourceDocid, Object value) {
            // System.out.println("addCitation(" + sourceDocid + ", " + value + ")");
            if (this.containsKey(value)) {
                addCitation(sourceDocid, (Integer) this.get(value));
            } else {
                log.debug("Would like to add citation " + value + " but cannot map it to the lucene id");
            }
        }

        public void addCitation(int sourceDocid, Integer targetDocid) {
            // System.out.println("addCitation(" + sourceDocid + "," + targetDocid+")");
            _add(citations, sourceDocid, targetDocid);
        }

        private void _add(List<ArrayIntList> target, int sourceDocid, int targetDocid) {

            // System.out.println("_add(" + sourceDocid + "," + targetDocid+")");

            if (target.get(sourceDocid) == null) {
                ArrayIntList pointer = new ArrayIntList(1);
                pointer.add(targetDocid);
                target.set(sourceDocid, pointer);
            } else {
                target.get(sourceDocid).add(targetDocid);
            }
        }

        public void inferCitationsFromReferences() {
            int i = -1;
            for (ArrayIntList refs : references) {
                i += 1;
                if (refs == null) {
                    continue;
                }
                for (int j = 0; j < refs.size(); j++) {
                    if (refs.get(j) == -1)
                        continue;
                    addCitation(refs.get(j), i);
                }
            }
        }

        public void inferReferencesFromCitations() {
            int i = -1;
            for (ArrayIntList refs : citations) {
                i += 1;
                if (refs == null) {
                    continue;
                }
                for (int j = 0; j < refs.size(); j++) {
                    if (refs.get(j) == -1)
                        continue;
                    addReference(refs.get(j), i);
                }
            }
        }

        private class CitationDataIterator implements Iterator<int[][]> {
            int cursor = 0; // index of next element to return

            public boolean hasNext() {
                return cursor != citations.size();
            }

            public int[][] next() {
                int i = cursor;
                if (i >= citations.size())
                    throw new NoSuchElementException();
                int[][] out = new int[2][];

                ArrayIntList v1 = references.get(cursor);
                ArrayIntList v2 = citations.get(cursor);

                out[0] = v1 != null ? v1.getElements() : new int[0];
                out[1] = v2 != null ? v2.getElements() : new int[0];

                cursor = i + 1;
                return out;
            }

            public void remove() {
                throw new UnsupportedOperationException();
            }

        }
    }

    @Override
    public void initializeCitationCache(int maxDocs) {
        relationships = new RelationshipLinkedHashMap<K, V>(maxDocs, 0.75f, true, 1024, 100f);
        ((RelationshipLinkedHashMap) relationships).initializeCitationCache(maxDocs);
        if (stats == null)
            stats = new CumulativeStats();
    }

    @Override
    public int getHighestDocid() {
        return maxDocid;
    }

}
