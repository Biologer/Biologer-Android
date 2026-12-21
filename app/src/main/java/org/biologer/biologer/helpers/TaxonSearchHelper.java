package org.biologer.biologer.helpers;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.preference.PreferenceManager;

import org.biologer.biologer.App;
import org.biologer.biologer.sql.SynonymsDb;
import org.biologer.biologer.sql.SynonymsDb_;
import org.biologer.biologer.sql.TaxaTranslationDb;
import org.biologer.biologer.sql.TaxaTranslationDb_;
import org.biologer.biologer.sql.TaxonDb;
import org.biologer.biologer.sql.TaxonDb_;
import org.biologer.biologer.sql.TaxonGroupsDb;

import io.objectbox.Box;
import io.objectbox.query.Query;
import io.objectbox.query.QueryBuilder;
import io.objectbox.query.QueryCondition;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class TaxonSearchHelper {

    /** Number of results returned to the caller after filtering. */
    private static final int MAX_RESULTS = 10;
    /** Over-fetched from ObjectBox, since some results may be filtered out by groups. */
    private static final int FETCH_LIMIT = 40;

    private final Context context;

    public TaxonSearchHelper(Context context) {
        this.context = context;
    }
    private static final String TAG = "Biologer.TaxaSearch";

    public List<TaxonDb> searchTaxa(String searchText, long group) {
        List<TaxonDb> allTaxaLists = new ArrayList<>();
        Set<Long> allTaxaIds = new HashSet<>();
        Set<String> enabledGroups = getEnabledGroups();
        String changedEnteredName = searchText.trim();

        // Part 1: Query latin names
        List<TaxonDb> latinNames = getTaxaFromLatinName(changedEnteredName);
        for (TaxonDb taxon : latinNames) {
            addTaxonToListSafely(taxon, allTaxaLists, allTaxaIds, group, enabledGroups);
        }

        // Part 2: Query native names
        List<TaxaTranslationDb> nativeNames = getTaxaFromNativeName(changedEnteredName);
        for (TaxaTranslationDb taxonTranslation : nativeNames) {
            TaxonDb taxon = getTaxonById(taxonTranslation.getTaxonId());
            if (taxon != null) {
                addTaxonToListSafely(taxon, allTaxaLists, allTaxaIds, group, enabledGroups);
            } else {
                Log.e(TAG, "Taxon is null for native name " + taxonTranslation.getNativeName() + "!");
            }
        }

        // Part 3: Query synonyms
        List<SynonymsDb> synonymsList = getTaxaFromSynonymName(changedEnteredName);
        for (SynonymsDb synonym : synonymsList) {
            TaxonDb taxon = getTaxonById(synonym.getTaxonId());
            if (taxon != null) {
                taxon.setLatinName(synonym.getName());
                addTaxonToListSafely(taxon, allTaxaLists, allTaxaIds, group, enabledGroups);
            } else {
                Log.e(TAG, "Taxon is null for synonym  " + synonym.getName() + "!");
            }
        }

        // Truncate to the number of results expected by the caller
        if (allTaxaLists.size() > MAX_RESULTS) {
            return new ArrayList<>(allTaxaLists.subList(0, MAX_RESULTS));
        }
        return allTaxaLists;
    }

    /**
     * Collects IDs of taxa groups enabled by the user in the Preferences screen.
     * Groups missing from SharedPreferences default to enabled.
     * Returns an empty set if no groups are defined, in which case no filtering is applied.
     */
    private Set<String> getEnabledGroups() {
        Set<String> enabledGroups = new HashSet<>();
        Box<TaxonGroupsDb> taxonGroupsBox = App.get().getBoxStore().boxFor(TaxonGroupsDb.class);
        try (Query<TaxonGroupsDb> query = taxonGroupsBox.query().build()) {
            for (TaxonGroupsDb group : query.find()) {
                String key = String.valueOf(group.getId());
                boolean enabled = PreferenceManager.getDefaultSharedPreferences(context)
                        .getBoolean(key, true);
                if (enabled) {
                    enabledGroups.add(key);
                }
            }
        }
        return enabledGroups;
    }

    /**
     * Parses the semicolon-delimited group IDs stored on the taxon (e.g. "5;12;").
     */
    private static Set<String> getTaxonGroups(TaxonDb taxon) {
        Set<String> groups = new HashSet<>();
        String rawGroups = taxon.getGroups();
        if (rawGroups != null) {
            for (String group : rawGroups.split(";")) {
                String trimmed = group.trim();
                if (!trimmed.isEmpty()) {
                    groups.add(trimmed);
                }
            }
        }
        return groups;
    }

    /**
     * Safely adds a TaxonDb object to the results list if it meets all criteria.
     * @param taxon Taxon object to add (must not be null).
     * @param allTaxaLists The list to add the taxon to.
     * @param allTaxaIds The Set for duplicate checking.
     * @param requiredGroup An explicit group ID to restrict results to, or 0 for no restriction.
     * @param enabledGroups IDs of groups enabled in Preferences. Empty set disables filtering.
     */
    private void addTaxonToListSafely(TaxonDb taxon, List<TaxonDb> allTaxaLists,
                                      Set<Long> allTaxaIds, long requiredGroup,
                                      Set<String> enabledGroups) {
        // Exit if there is no taxon
        if (taxon == null) {
            return;
        }

        // Exit on duplicated taxon ID
        if (allTaxaIds.contains(taxon.getId())) {
            return;
        }

        // Exact set of groups this taxon belongs to
        Set<String> taxonGroups = getTaxonGroups(taxon);

        // Check for an explicit group restriction (e.g. timed counts) - 0 skips the check
        if (requiredGroup > 0 && !taxonGroups.contains(String.valueOf(requiredGroup))) {
            return;
        }

        // Preferences filter: show the taxon if it belongs to at least one enabled group.
        // Taxa without any group always pass, and an empty enabledGroups disables the filter.
        if (!enabledGroups.isEmpty() && !taxonGroups.isEmpty()
                && !belongsToEnabledGroup(taxonGroups, enabledGroups)) {
            return;
        }

        // Localize the name
        String localizedName = getLocalisedLatinName(taxon);
        taxon.setLatinName(localizedName);

        // Add to results
        allTaxaLists.add(taxon);
        allTaxaIds.add(taxon.getId());
    }

    /**
     * Returns true if the taxon belongs to at least one of the enabled groups.
     */
    private static boolean belongsToEnabledGroup(Set<String> taxonGroups, Set<String> enabledGroups) {
        for (String group : taxonGroups) {
            if (enabledGroups.contains(group)) {
                return true;
            }
        }
        return false;
    }

    private List<SynonymsDb> getTaxaFromSynonymName(String name) {
        Box<SynonymsDb> synonymsDbBox = App.get().getBoxStore().boxFor(SynonymsDb.class);

        try (Query<SynonymsDb> synonymsQuery = synonymsDbBox
                .query(SynonymsDb_.name.contains(name,
                        QueryBuilder.StringOrder.CASE_INSENSITIVE))
                .build()) {
            return synonymsQuery.find(0, FETCH_LIMIT);
        }
    }

    private List<TaxonDb> getTaxaFromLatinName(String name) {
        Box<TaxonDb> taxonDataBox = App.get().getBoxStore().boxFor(TaxonDb.class);
        try (Query<TaxonDb> queryLatinName = taxonDataBox
                .query(TaxonDb_.latinName.contains(name,
                        QueryBuilder.StringOrder.CASE_INSENSITIVE))
                .build()) {
            return queryLatinName.find(0, FETCH_LIMIT);
        }
    }

    private List<TaxaTranslationDb> getTaxaFromNativeName(String changedEnteredName) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        String localeScript = Localisation.getLocaleScript();

        Box<TaxaTranslationDb> box = App.get().getBoxStore().boxFor(TaxaTranslationDb.class);

        boolean includeEnglish = preferences.getBoolean("english_names", false);

        QueryCondition<TaxaTranslationDb> cond;

        if ("sr".equals(localeScript)) {
            // Grouped: (sr AND name) OR (sr-Latn AND name) [OR (en AND name)]
            QueryCondition<TaxaTranslationDb> cSr = TaxaTranslationDb_.locale.equal("sr")
                    .and(TaxaTranslationDb_.nativeName.contains(changedEnteredName,
                            QueryBuilder.StringOrder.CASE_INSENSITIVE));
            QueryCondition<TaxaTranslationDb> cSrLatn = TaxaTranslationDb_.locale.equal("sr-Latn")
                    .and(TaxaTranslationDb_.nativeName.contains(changedEnteredName,
                            QueryBuilder.StringOrder.CASE_INSENSITIVE));

            if (includeEnglish) {
                QueryCondition<TaxaTranslationDb> cEn = TaxaTranslationDb_.locale.equal("en")
                        .and(TaxaTranslationDb_.nativeName.contains(changedEnteredName,
                                QueryBuilder.StringOrder.CASE_INSENSITIVE));
                cond = cEn.or(cSr).or(cSrLatn);
            } else {
                cond = cSr.or(cSrLatn);
            }

        } else {
            // Grouped: (local AND name) [OR (en AND name)]
            QueryCondition<TaxaTranslationDb> cLocal = TaxaTranslationDb_.locale.equal(localeScript)
                    .and(TaxaTranslationDb_.nativeName.contains(changedEnteredName,
                            QueryBuilder.StringOrder.CASE_INSENSITIVE));

            if (includeEnglish) {
                QueryCondition<TaxaTranslationDb> cEn = TaxaTranslationDb_.locale.equal("en")
                        .and(TaxaTranslationDb_.nativeName.contains(changedEnteredName,
                                QueryBuilder.StringOrder.CASE_INSENSITIVE));
                cond = cEn.or(cLocal);
            } else {
                cond = cLocal;
            }
        }

        try (Query<TaxaTranslationDb> query = box.query(cond).build()) {
            return query.find(0, FETCH_LIMIT);
        }
    }

    private static TaxonDb getTaxonById(long taxon_id) {
        Box<TaxonDb> taxonDbBox = App.get().getBoxStore().boxFor(TaxonDb.class);
        try (Query<TaxonDb> taxonDbQuery = taxonDbBox
                .query(TaxonDb_.id.equal(taxon_id))
                .build()) {
            return taxonDbQuery.findFirst();
        }
    }

    public static String getLocalisedLatinName(TaxonDb taxon) {
        // Query native name
        String nativeName = getTaxonTranslationStringById(taxon.getId());

        // Return the value
        return formatLatinAndNativeName(taxon.getLatinName(), nativeName);
    }

    public static String getLocalisedLatinName(long taxonId) {
        // Query taxon
        TaxonDb taxon = getTaxonById(taxonId);
        // Query native name
        String nativeName = getTaxonTranslationStringById(taxonId);
        // Return the value
        if (taxon != null) {
            return formatLatinAndNativeName(taxon.getLatinName(), nativeName);
        } else {
            return null;
        }
    }

    private static String getTaxonTranslationStringById(long taxonId) {
        TaxaTranslationDb nativeName = getTaxonTranslationById(taxonId);
        String nativeNameString = (nativeName != null) ? nativeName.getNativeName() : null;
        return (nativeNameString == null || nativeNameString.isEmpty()) ? null : nativeNameString;
    }

    private static TaxaTranslationDb getTaxonTranslationById(long taxonId) {
        String localeScript = Localisation.getLocaleScript();

        Box<TaxaTranslationDb> taxaTranslationDataBox = App.get().getBoxStore().boxFor(TaxaTranslationDb.class);
        try (Query<TaxaTranslationDb> query_taxon_translation = taxaTranslationDataBox
                .query(TaxaTranslationDb_.taxonId.equal(taxonId)
                        .and(TaxaTranslationDb_.locale.equal(localeScript)))
                .build()) {
            return query_taxon_translation.findFirst();
        }
    }

    private static String formatLatinAndNativeName(String latinName, String nativeName) {
        if (nativeName != null) {
            return latinName + " (" + nativeName + ")";
        } else {
            return latinName;
        }
    }
}