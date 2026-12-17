package dev.pshell.skin.data

import dev.pshell.lib.ui.tr


/**
 * The ingredient check without AI: a bundled table of common INCI names
 * (what they do, which concerns they help, what the EU bans or restricts,
 * pregnancy) and the rules that turn it and the profile into Safety, For you
 * and Does. Unknown names stay as they are ("unknown"), nothing is guessed.
 */
enum class Flag { None, Info, Caution, Avoid }

data class Ing(
	val name: String,
	val aliases: List<String> = emptyList(),
	val fx: List<String> = emptyList(),
	val helps: List<String> = emptyList(),
	/** a main active: two products with the same group are a duplicate */
	val group: String? = null,
	/** retinoid, exfoliant, vitc, bpo */
	val tag: String? = null,
	val flag: Flag = Flag.None,
	val why: String = "",
	/** null, "caution" or "avoid" in pregnancy and while breastfeeding */
	val preg: String? = null,
	/** what the avoid list can name instead of the ingredient: Fragrance, Alcohol, Essential oils */
	val family: String? = null,
	val pores: Boolean = false,
	val note: String = "",
)

object Inci {
	val CONCERNS = listOf("Blemishes", "Even tone", "Dryness", "Redness", "Anti-age", "Pores")
	val TYPES = listOf("Dry", "Normal", "Combination", "Oily")
	val FAMILIES = listOf("Fragrance", "Alcohol", "Essential oils")

	private const val RET = "Retinoid"
	private val ALLERGEN = "Fragrance allergen (EU label)"

	val TABLE: List<Ing> = listOf(
		// retinoids
		Ing("Retinol", fx = listOf("Renews skin", "Smooths lines"), helps = listOf("Anti-age", "Blemishes", "Even tone"), group = RET, tag = "retinoid", preg = "avoid", flag = Flag.Info, why = "EU limit 0.3 % in face products"),
		Ing("Retinal", listOf("Retinaldehyde"), fx = listOf("Renews skin", "Smooths lines"), helps = listOf("Anti-age", "Blemishes", "Even tone"), group = RET, tag = "retinoid", preg = "avoid"),
		Ing("Retinyl palmitate", fx = listOf("Renews skin"), helps = listOf("Anti-age"), group = RET, tag = "retinoid", preg = "avoid"),
		Ing("Hydroxypinacolone retinoate", listOf("Granactive retinoid"), fx = listOf("Renews skin", "Smooths lines"), helps = listOf("Anti-age", "Blemishes"), group = RET, tag = "retinoid", preg = "avoid"),
		Ing("Bakuchiol", fx = listOf("Smooths lines"), helps = listOf("Anti-age"), group = "Bakuchiol"),
		// acids
		Ing("Salicylic acid", listOf("Beta hydroxy acid"), fx = listOf("Unclogs pores", "Exfoliates"), helps = listOf("Blemishes", "Pores"), group = "BHA", tag = "exfoliant", preg = "caution"),
		Ing("Glycolic acid", fx = listOf("Exfoliates", "Evens tone"), helps = listOf("Even tone", "Anti-age"), group = "AHA", tag = "exfoliant", note = "Makes skin sun-sensitive, use SPF"),
		Ing("Lactic acid", fx = listOf("Exfoliates gently", "Hydrates"), helps = listOf("Even tone", "Dryness"), group = "AHA", tag = "exfoliant", note = "Makes skin sun-sensitive, use SPF"),
		Ing("Mandelic acid", fx = listOf("Exfoliates gently"), helps = listOf("Blemishes", "Even tone"), group = "AHA", tag = "exfoliant"),
		Ing("Gluconolactone", fx = listOf("Exfoliates gently", "Hydrates"), helps = listOf("Even tone"), group = "PHA", tag = "exfoliant"),
		Ing("Azelaic acid", fx = listOf("Calms blemishes", "Evens tone", "Calms redness"), helps = listOf("Blemishes", "Redness", "Even tone"), group = "Azelaic acid"),
		Ing("Tranexamic acid", fx = listOf("Fades dark spots"), helps = listOf("Even tone"), group = "Tranexamic acid"),
		Ing("Kojic acid", fx = listOf("Fades dark spots"), helps = listOf("Even tone"), group = "Brightening", flag = Flag.Info, why = "EU limit 1 % in face products"),
		Ing("Alpha-arbutin", listOf("Alpha arbutin"), fx = listOf("Fades dark spots"), helps = listOf("Even tone"), group = "Brightening"),
		// vitamin C
		Ing("Ascorbic acid", listOf("Vitamin C", "L-ascorbic acid"), fx = listOf("Antioxidant", "Evens tone"), helps = listOf("Even tone", "Anti-age"), group = "Vitamin C", tag = "vitc"),
		Ing("Sodium ascorbyl phosphate", fx = listOf("Antioxidant", "Evens tone"), helps = listOf("Even tone", "Blemishes"), group = "Vitamin C"),
		Ing("Magnesium ascorbyl phosphate", fx = listOf("Antioxidant", "Evens tone"), helps = listOf("Even tone"), group = "Vitamin C"),
		Ing("Ascorbyl glucoside", fx = listOf("Antioxidant", "Evens tone"), helps = listOf("Even tone"), group = "Vitamin C"),
		Ing("3-O-Ethyl ascorbic acid", listOf("Ethyl ascorbic acid"), fx = listOf("Antioxidant", "Evens tone"), helps = listOf("Even tone"), group = "Vitamin C"),
		Ing("Tetrahexyldecyl ascorbate", fx = listOf("Antioxidant", "Evens tone"), helps = listOf("Even tone", "Anti-age"), group = "Vitamin C"),
		// more actives
		Ing("Niacinamide", listOf("Nicotinamide", "Vitamin B3"), fx = listOf("Refines pores", "Evens tone", "Strengthens barrier"), helps = listOf("Pores", "Even tone", "Blemishes", "Redness"), group = "Niacinamide"),
		Ing("Benzoyl peroxide", fx = listOf("Fights acne bacteria"), helps = listOf("Blemishes"), group = "Benzoyl peroxide", tag = "bpo", flag = Flag.Info, why = "Dries out, bleaches fabric"),
		Ing("Sulfur", fx = listOf("Calms blemishes"), helps = listOf("Blemishes")),
		Ing("Zinc PCA", fx = listOf("Controls oil"), helps = listOf("Blemishes", "Pores")),
		Ing("Palmitoyl tripeptide-1", fx = listOf("Firms"), helps = listOf("Anti-age"), group = "Peptides"),
		Ing("Palmitoyl tetrapeptide-7", fx = listOf("Firms"), helps = listOf("Anti-age"), group = "Peptides"),
		Ing("Acetyl hexapeptide-8", listOf("Argireline"), fx = listOf("Smooths lines"), helps = listOf("Anti-age"), group = "Peptides"),
		Ing("Copper tripeptide-1", fx = listOf("Firms", "Repairs"), helps = listOf("Anti-age"), group = "Peptides"),
		Ing("Caffeine", fx = listOf("De-puffs")),
		// soothing
		Ing("Centella asiatica extract", listOf("Centella", "Cica", "Centella asiatica leaf extract"), fx = listOf("Soothes", "Calms redness"), helps = listOf("Redness")),
		Ing("Madecassoside", fx = listOf("Soothes"), helps = listOf("Redness")),
		Ing("Panthenol", listOf("Pro-vitamin B5", "D-panthenol"), fx = listOf("Soothes", "Hydrates"), helps = listOf("Redness", "Dryness")),
		Ing("Allantoin", fx = listOf("Soothes"), helps = listOf("Redness")),
		Ing("Bisabolol", fx = listOf("Soothes"), helps = listOf("Redness")),
		Ing("Aloe barbadensis leaf juice", listOf("Aloe vera", "Aloe barbadensis leaf extract"), fx = listOf("Soothes"), helps = listOf("Redness")),
		Ing("Camellia sinensis leaf extract", listOf("Green tea", "Green tea extract"), fx = listOf("Antioxidant")),
		Ing("Propolis extract", listOf("Propolis"), fx = listOf("Soothes")),
		Ing("Snail secretion filtrate", fx = listOf("Hydrates")),
		// hydration and barrier
		Ing("Hyaluronic acid", fx = listOf("Hydrates"), helps = listOf("Dryness")),
		Ing("Sodium hyaluronate", fx = listOf("Hydrates"), helps = listOf("Dryness")),
		Ing("Hydrolyzed hyaluronic acid", fx = listOf("Hydrates"), helps = listOf("Dryness")),
		Ing("Glycerin", listOf("Glycerol"), fx = listOf("Hydrates"), helps = listOf("Dryness")),
		Ing("Urea", fx = listOf("Hydrates", "Softens"), helps = listOf("Dryness")),
		Ing("Sodium PCA", fx = listOf("Hydrates"), helps = listOf("Dryness")),
		Ing("Betaine", fx = listOf("Hydrates")),
		Ing("Trehalose", fx = listOf("Hydrates")),
		Ing("Ceramide NP", fx = listOf("Repairs barrier"), helps = listOf("Dryness", "Redness")),
		Ing("Ceramide AP", fx = listOf("Repairs barrier"), helps = listOf("Dryness", "Redness")),
		Ing("Ceramide EOP", fx = listOf("Repairs barrier"), helps = listOf("Dryness", "Redness")),
		Ing("Ceramides", fx = listOf("Repairs barrier"), helps = listOf("Dryness", "Redness")),
		Ing("Cholesterol", fx = listOf("Repairs barrier"), helps = listOf("Dryness")),
		Ing("Phytosphingosine", fx = listOf("Repairs barrier")),
		Ing("Squalane", fx = listOf("Moisturises"), helps = listOf("Dryness")),
		Ing("Butyrospermum parkii butter", listOf("Shea butter", "Butyrospermum parkii (shea) butter"), fx = listOf("Nourishes"), helps = listOf("Dryness")),
		Ing("Petrolatum", listOf("Vaseline"), fx = listOf("Seals in moisture"), helps = listOf("Dryness")),
		Ing("Paraffinum liquidum", listOf("Mineral oil"), fx = listOf("Seals in moisture"), helps = listOf("Dryness")),
		Ing("Dimethicone", fx = listOf("Smooths")),
		Ing("Simmondsia chinensis seed oil", listOf("Jojoba oil"), fx = listOf("Moisturises"), helps = listOf("Dryness")),
		Ing("Argania spinosa kernel oil", listOf("Argan oil"), fx = listOf("Nourishes"), helps = listOf("Dryness")),
		Ing("Prunus amygdalus dulcis oil", listOf("Sweet almond oil", "Almond oil"), fx = listOf("Nourishes"), helps = listOf("Dryness")),
		Ing("Cocos nucifera oil", listOf("Coconut oil"), fx = listOf("Nourishes"), helps = listOf("Dryness"), pores = true),
		Ing("Isopropyl myristate", fx = listOf("Softens"), pores = true),
		Ing("Isopropyl palmitate", fx = listOf("Softens"), pores = true),
		Ing("Lanolin", fx = listOf("Nourishes"), helps = listOf("Dryness")),
		Ing("Tocopherol", listOf("Vitamin E"), fx = listOf("Antioxidant")),
		Ing("Tocopheryl acetate", fx = listOf("Antioxidant")),
		Ing("Ferulic acid", fx = listOf("Antioxidant"), helps = listOf("Anti-age")),
		// cleansing, scrubs
		Ing("Maris sal", listOf("Sea salt"), fx = listOf("Exfoliates")),
		Ing("Sucrose", listOf("Sugar"), fx = listOf("Exfoliates")),
		Ing("Cocamidopropyl betaine", fx = listOf("Cleanses")),
		Ing("Decyl glucoside", fx = listOf("Cleanses")),
		Ing("Coco-glucoside", fx = listOf("Cleanses")),
		Ing("Sodium cocoyl isethionate", fx = listOf("Cleanses")),
		Ing("Sodium laureth sulfate", fx = listOf("Cleanses")),
		Ing("Sodium lauryl sulfate", fx = listOf("Cleanses"), flag = Flag.Info, why = "Can dry out and irritate"),
		// sun protection
		Ing("Zinc oxide", fx = listOf("Sun protection", "Soothes"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Titanium dioxide", fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Ethylhexyl methoxycinnamate", listOf("Octinoxate"), fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Butyl methoxydibenzoylmethane", listOf("Avobenzone"), fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Bis-ethylhexyloxyphenol methoxyphenyl triazine", listOf("Tinosorb S", "Bemotrizinol"), fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Diethylamino hydroxybenzoyl hexyl benzoate", fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Ethylhexyl triazone", fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Ethylhexyl salicylate", listOf("Octisalate"), fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Octocrylene", fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF"),
		Ing("Homosalate", fx = listOf("Sun protection"), helps = listOf("Anti-age", "Even tone"), group = "SPF", flag = Flag.Info, why = "EU limit 7.34 % in face products"),
		Ing("Benzophenone-3", listOf("Oxybenzone"), fx = listOf("Sun protection"), group = "SPF", flag = Flag.Caution, why = "Restricted in the EU (max 6 %), hormone concerns"),
		// alcohol: drying ones in the family, fatty alcohols are not
		Ing("Alcohol denat.", listOf("Alcohol denat", "Alcohol", "SD alcohol", "Ethanol", "Denatured alcohol"), flag = Flag.Caution, why = "Can dry out and irritate", family = "Alcohol"),
		Ing("Cetearyl alcohol", fx = listOf("Softens")),
		Ing("Cetyl alcohol", fx = listOf("Softens")),
		Ing("Stearyl alcohol", fx = listOf("Softens")),
		Ing("Benzyl alcohol", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		// fragrance and the EU-labelled allergens
		Ing("Parfum", listOf("Fragrance", "Aroma", "Perfume"), flag = Flag.Caution, why = "Common cause of irritation", family = "Fragrance"),
		Ing("Limonene", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Linalool", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Citronellol", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Geraniol", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Citral", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Eugenol", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Isoeugenol", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Coumarin", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Benzyl benzoate", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Benzyl salicylate", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Benzyl cinnamate", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Cinnamal", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Cinnamyl alcohol", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Farnesol", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Hexyl cinnamal", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Amyl cinnamal", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Hydroxycitronellal", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Alpha-isomethyl ionone", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Anise alcohol", flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		Ing("Evernia prunastri extract", listOf("Oakmoss"), flag = Flag.Info, why = ALLERGEN, family = "Fragrance"),
		// essential oils
		Ing("Melaleuca alternifolia leaf oil", listOf("Tea tree oil"), fx = listOf("Calms blemishes"), helps = listOf("Blemishes"), flag = Flag.Caution, why = "Can irritate, allergen when oxidised", family = "Essential oils"),
		Ing("Lavandula angustifolia oil", listOf("Lavender oil"), flag = Flag.Caution, why = "Can irritate", family = "Essential oils"),
		Ing("Mentha piperita oil", listOf("Peppermint oil"), flag = Flag.Caution, why = "Can irritate", family = "Essential oils"),
		Ing("Eucalyptus globulus leaf oil", listOf("Eucalyptus oil"), flag = Flag.Caution, why = "Can irritate", family = "Essential oils"),
		Ing("Rosmarinus officinalis leaf oil", listOf("Rosemary oil"), flag = Flag.Caution, why = "Can irritate", family = "Essential oils"),
		Ing("Citrus limon peel oil", listOf("Lemon oil"), flag = Flag.Caution, why = "Can irritate, makes skin sun-sensitive", family = "Essential oils"),
		Ing("Citrus aurantium bergamia peel oil", listOf("Bergamot oil"), flag = Flag.Caution, why = "Can irritate, makes skin sun-sensitive", family = "Essential oils"),
		Ing("Citrus aurantium dulcis peel oil", listOf("Orange oil"), flag = Flag.Caution, why = "Can irritate", family = "Essential oils"),
		// banned or restricted in the EU
		Ing("Hydroquinone", flag = Flag.Avoid, why = "Not allowed in EU cosmetics", preg = "avoid"),
		Ing("Methylisothiazolinone", flag = Flag.Avoid, why = "Banned in leave-on products in the EU, strong allergen"),
		Ing("Methylchloroisothiazolinone", flag = Flag.Caution, why = "Strong allergen, EU: rinse-off products only"),
		Ing("Butylphenyl methylpropional", listOf("Lilial"), flag = Flag.Avoid, why = "Banned in the EU since 2022"),
		Ing("Isopropylparaben", flag = Flag.Avoid, why = "Banned in the EU"),
		Ing("Isobutylparaben", flag = Flag.Avoid, why = "Banned in the EU"),
		Ing("Phenylparaben", flag = Flag.Avoid, why = "Banned in the EU"),
		Ing("Benzylparaben", flag = Flag.Avoid, why = "Banned in the EU"),
		Ing("Pentylparaben", flag = Flag.Avoid, why = "Banned in the EU"),
		Ing("Formaldehyde", flag = Flag.Avoid, why = "Not allowed in EU cosmetics"),
		Ing("Quaternium-15", flag = Flag.Avoid, why = "Banned in the EU"),
		Ing("DMDM hydantoin", flag = Flag.Caution, why = "Releases formaldehyde, allergen"),
		Ing("Imidazolidinyl urea", flag = Flag.Caution, why = "Releases formaldehyde, allergen"),
		Ing("Diazolidinyl urea", flag = Flag.Caution, why = "Releases formaldehyde, allergen"),
		Ing("2-Bromo-2-nitropropane-1,3-diol", listOf("Bronopol"), flag = Flag.Caution, why = "Releases formaldehyde, allergen"),
		Ing("Triclosan", flag = Flag.Caution, why = "Restricted in the EU"),
		// the base: known, no effect worth showing
		Ing("Aqua", listOf("Water", "Eau", "Aqua (water)", "Water (aqua)")),
		Ing("Butylene glycol"), Ing("Propylene glycol"), Ing("Pentylene glycol"), Ing("Propanediol"), Ing("1,2-Hexanediol"),
		Ing("Methylpropanediol"), Ing("Caprylic/capric triglyceride"), Ing("Xanthan gum"), Ing("Carbomer"), Ing("Sodium hydroxide"),
		Ing("Citric acid"), Ing("Phenoxyethanol"), Ing("Ethylhexylglycerin"), Ing("Disodium EDTA"), Ing("Sodium benzoate"),
		Ing("Potassium sorbate"), Ing("Polysorbate 20"), Ing("Glyceryl stearate"), Ing("PEG-100 stearate"), Ing("Sodium chloride"),
		Ing("Lecithin"), Ing("Sodium citrate"), Ing("Isohexadecane"), Ing("Isododecane"), Ing("Cyclopentasiloxane"), Ing("Silica"),
		Ing("Mica"), Ing("Methylparaben"), Ing("Ethylparaben"), Ing("Propylparaben"), Ing("Butylparaben"), Ing("Tromethamine"),
		Ing("Ammonium acryloyldimethyltaurate/VP copolymer"), Ing("Sodium polyacrylate"), Ing("Hydroxyethylcellulose"),
		Ing("Caprylyl glycol"), Ing("Glyceryl caprylate"), Ing("Cetearyl olivate"), Ing("Sorbitan olivate"), Ing("Polyglyceryl-3 diisostearate"),
	)

	private val byName: Map<String, Ing> = HashMap<String, Ing>().also { map ->
		for (ing in TABLE) {
			map[norm(ing.name)] = ing
			for (a in ing.aliases) map.putIfAbsent(norm(a), ing)
		}
	}

	fun norm(text: String): String = text.lowercase().replace(Regex("[*•·]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.', ',', ';')

	/** the table's entry for a name, exact or with a small reading error (OCR) */
	fun find(name: String): Ing? {
		val n = norm(name)
		byName[n]?.let { return it }
		// "Parfum (Fragrance)", "Aqua/Water/Eau": each part
		for (part in n.split('/', '(', ')').map { it.trim() }.filter { it.length >= 3 }) byName[part]?.let { return it }
		if (n.length < 6) return null
		val limit = if (n.length >= 12) 2 else 1
		return byName.entries.firstOrNull { (k, _) -> kotlin.math.abs(k.length - n.length) <= limit && distance(k, n, limit) <= limit }?.value
	}

	/** the table's spelling of a name, or the name as written */
	fun canonical(name: String): String = find(name)?.name ?: name.trim().replaceFirstChar { it.uppercase() }

	/**
	 * An ingredient list as printed: after "Ingredients:"/"INCI:"/"Inhaltsstoffe:"
	 * when there is such a word, split at commas, without percentages and
	 * "may contain" tails; each name in the table's spelling.
	 */
	fun parse(text: String): List<String> {
		var t = text.replace('\n', ' ')
		Regex("(?i)(ingredients|inci|inhaltsstoffe|ingrédients|zutaten)\\s*[:：]").find(t)?.let { t = t.substring(it.range.last + 1) }
		t = t.split(Regex("(?i)\\b(may contain|kann enthalten|\\+/-)")).first()
		return t.split(',', ';', '•').asSequence()
			.map { it.replace(Regex("\\d+([.,]\\d+)?\\s*%"), "").replace(Regex("\\[.*?]"), "").trim().trimEnd('.') }
			.filter { it.length in 2..80 && it.any(Char::isLetter) }
			.map(::canonical)
			.distinct().toList()
	}

	private fun distance(a: String, b: String, limit: Int): Int {
		var prev = IntArray(b.length + 1) { it }
		for (i in 1..a.length) {
			val cur = IntArray(b.length + 1)
			cur[0] = i
			var best = cur[0]
			for (j in 1..b.length) {
				cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
				best = minOf(best, cur[j])
			}
			if (best > limit) return limit + 1
			prev = cur
		}
		return prev[b.length]
	}

	/** whether [avoid] (ingredients or families) names this ingredient */
	fun avoided(name: String, avoid: List<String>): Boolean {
		val ing = find(name)
		return avoid.any { a -> norm(a) == norm(name) || (ing != null && (norm(a) == norm(ing.name) || ing.family != null && norm(a) == norm(ing.family))) }
	}

	fun tags(ings: List<String>): Set<String> = ings.mapNotNull { find(it)?.tag }.toSet()

	/** a sensible default for how often a product is used, per week */
	fun defaultRec(ings: List<String>, name: String): Int {
		val t = tags(ings)
		return when {
			"retinoid" in t -> 3
			"exfoliant" in t -> 2
			Regex("(?i)mask|maske|scrub|peeling").containsMatchIn(name) -> 1
			ings.any { find(it)?.group == "SPF" } -> 7
			Regex("(?i)cleanser|wash|reinig|micellar|cleansing").containsMatchIn(name) -> 14
			else -> 7
		}
	}
}

enum class Safety { Safe, Caution, Avoid }
enum class Fit { Yes, Maybe, No }

data class Check(val safety: Safety, val notes: List<String>, val does: List<String>, val fit: Fit, val why: List<String>, val unknown: List<String>)

/**
 * Safety (bans, allergens, pregnancy), For you (her concerns, a main active she
 * already has, her avoid list, how she rated the same active, a routine
 * conflict) and Does. [others] are her other products.
 */
fun check(product: Product, others: List<Product>, profile: Profile): Check {
	var safety = Safety.Safe
	val notes = ArrayList<String>()
	val why = ArrayList<String>()
	var score = 0
	fun worse(to: Safety) { if (to.ordinal > safety.ordinal) safety = to }
	val unknown = ArrayList<String>()
	for (name in product.ings) {
		if (Inci.avoided(name, profile.avoid)) { score -= 3; why += tr("%s is on your avoid list", name) }
		val ing = Inci.find(name)
		if (ing == null) { unknown += name; continue }
		when (ing.flag) {
			Flag.Avoid -> { worse(Safety.Avoid); notes += "${ing.name} · ${tr(ing.why)}" }
			Flag.Caution -> { worse(Safety.Caution); notes += "${ing.name} · ${tr(ing.why)}" }
			Flag.Info -> notes += "${ing.name} · ${tr(ing.why)}"
			Flag.None -> {}
		}
		if (profile.preg && ing.preg != null) {
			worse(if (ing.preg == "avoid") Safety.Avoid else Safety.Caution)
			notes += "${ing.name} · " + if (ing.preg == "avoid") tr("not in pregnancy") else tr("ask your doctor in pregnancy")
		}
		if (ing.note.isNotEmpty()) notes += "${ing.name} · ${tr(ing.note)}"
		if (ing.pores && "Blemishes" in profile.concerns) { score -= 1; why += tr("%s may clog pores", ing.name) }
	}
	val known = product.ings.mapNotNull(Inci::find)
	val does = known.flatMap { it.fx }.distinct().take(6).map { tr(it) }
	val helps = profile.concerns.filter { c -> known.any { c in it.helps } }
	if (helps.isNotEmpty()) { score += 2 * minOf(2, helps.size); why.add(0, tr("Helps with %s", helps.joinToString(", ") { if (dev.pshell.lib.ui.Lang.de) tr(it) else tr(it).lowercase() })) }
	else if (profile.concerns.isNotEmpty()) why.add(0, tr("None of your concerns"))
	val mine = others.filter { it.id != product.id && !it.task }
	for (group in known.mapNotNull { it.group }.distinct()) {
		val same = { p: Product -> p.ings.any { Inci.find(it)?.group == group } }
		val leaveOn = mine.filter { it.status == Status.Mine && !it.rinseOff() && same(it) }
		val dup = leaveOn.firstOrNull { p -> p.ings.firstOrNull()?.let { Inci.find(it)?.group } == group } ?: leaveOn.firstOrNull()
		if (dup != null && !product.rinseOff()) { score -= 3; why += tr("%s already in %s", group, dup.name) }
		val rated = mine.filter { it.effect > 0 && same(it) }.maxByOrNull { it.effect }
		if (rated != null && rated.effect >= 4) { score += 1; why += tr("You gave %s %d★ for effect", rated.name, rated.effect) }
		else if (rated != null && rated.effect <= 2) { score -= 1; why += tr("%s did little for you in %s", group, rated.name) }
	}
	val tags = Inci.tags(product.ings)
	val clash = when {
		"exfoliant" in tags -> mine.firstOrNull { it.status == Status.Mine && "retinoid" in it.tags }
		"retinoid" in tags -> mine.firstOrNull { it.status == Status.Mine && ("exfoliant" in it.tags || "bpo" in it.tags) }
		"vitc" in tags -> mine.firstOrNull { it.status == Status.Mine && "retinoid" in it.tags }
		else -> null
	}
	if (clash != null) why += tr("Not on the same evening as %s", clash.name)
	val fit = when {
		safety == Safety.Avoid -> Fit.No
		score >= 2 -> Fit.Yes
		score >= 0 -> Fit.Maybe
		else -> Fit.No
	}
	return Check(safety, notes.distinct(), does, fit, why.distinct(), unknown)
}

/** the ingredients that may have caused a reaction: in [suspects], not in products she rated 4★+ for feel */
fun culprits(suspects: List<Product>, all: List<Product>, avoid: List<String>): List<String> {
	val ids = suspects.map { it.id }.toSet()
	val good = all.filter { it.id !in ids && it.feel >= 4 }.flatMap { it.ings }.map(Inci::norm).toSet()
	return suspects.flatMap { it.ings }.distinct()
		.filter { Inci.norm(it) !in good && !Inci.avoided(it, avoid) && Inci.find(it)?.name != "Aqua" }
		.sortedByDescending { (Inci.find(it)?.flag?.ordinal ?: 0) + if (Inci.find(it)?.family != null) 1 else 0 }
}
