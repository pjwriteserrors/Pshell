// The rhymes dictionary, made at build time from the same sources the PC uses
// (scripts/rhymes/phonetics.py): the CMU Pronouncing Dictionary and the list of
// the 50 000 most used words, the local copies when there are, else fetched once
// into the build dir. Written as one compact asset, rhymes/dict.bin, read by
// engine/Phonetics.kt, with rhymes/NOTICE.txt (the attributions) beside it.
//
// dict.bin, big-endian:
//   "RHY1"
//   u8 phones, then each phone: u8 length, ASCII            ("AA0", "AA1", … "ZH")
//   u32 words                                               every CMU word and every listed word
//   u8[words] UTF-8 length of each word
//   bytes     the words, sorted by their UTF-8 bytes (unsigned), no separators
//   u16[words] rank in the usage list (its line), 0xFFFF: not listed
//   u8[words] how many pronunciations (0: only in the usage list)
//   u32 prons
//   u8[prons] phones in each pronunciation, in the dictionary's order
//   u32 phones
//   u8[phones] the phones, as indexes into the table on top

val rhymesHome = System.getProperty("user.home")
val rhymesData = File((System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotEmpty() } ?: "$rhymesHome/.local/share") + "/pshell/rhymes")
val rhymesCache = File((System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotEmpty() } ?: "$rhymesHome/.cache") + "/pshell")
val rhymesAssets = layout.buildDirectory.dir("generated/rhymes/assets").get().asFile
val rhymesDownloads = layout.buildDirectory.dir("rhymes-download").get().asFile

tasks.register("rhymesDict") {
	description = "Builds the rhymes dictionary asset from the CMU dictionary and the usage list"
	val cmuLocal = File(rhymesData, "cmudict.dict")
	val usageOwn = File(rhymesData, "en_50k.txt")
	val usageAutocorrect = File(rhymesCache, "autocorrect/en.txt")
	val cmuUrl = "https://raw.githubusercontent.com/cmusphinx/cmudict/master/cmudict.dict"
	val usageUrl = "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/en/en_50k.txt"
	val downloads = rhymesDownloads
	val outDir = File(rhymesAssets, "rhymes")
	inputs.files(cmuLocal, usageOwn, usageAutocorrect).withPropertyName("sources").optional()
	inputs.property("urls", "$cmuUrl $usageUrl")
	inputs.property("format", 1)
	outputs.dir(rhymesAssets)

	doLast {
		fun fetched(url: String, name: String): File {
			val file = File(downloads, name)
			if (!file.exists()) {
				downloads.mkdirs()
				val part = File(downloads, "$name.part")
				java.net.URI(url).toURL().openConnection().apply {
					setRequestProperty("User-Agent", "Pshell-Rhymes/1.0")
					connectTimeout = 60_000
					readTimeout = 60_000
				}.getInputStream().use { input -> part.outputStream().use { input.copyTo(it) } }
				if (!part.renameTo(file)) error("could not keep $file")
			}
			return file
		}

		// Python's str.splitlines()
		fun splitLines(text: String): List<String> {
			val out = ArrayList<String>()
			var start = 0
			var i = 0
			while (i < text.length) {
				val c = text[i]
				if (c == '\n' || c == '\r' || c == '\u000b' || c == '\u000c' || c == '\u001c' || c == '\u001d' || c == '\u001e' ||
					c == '\u0085' || c == ' ' || c == ' '
				) {
					out.add(text.substring(start, i))
					if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
					start = i + 1
				}
				i++
			}
			if (start < text.length) out.add(text.substring(start))
			return out
		}

		val cmu = if (cmuLocal.exists()) cmuLocal else fetched(cmuUrl, "cmudict.dict")
		val usage = when {
			usageOwn.exists() -> usageOwn
			usageAutocorrect.exists() -> usageAutocorrect
			else -> fetched(usageUrl, "en_50k.txt")
		}

		// phonetics.Phonetics.parse
		val variant = Regex("\\(\\d+\\)$")
		val space = Regex("\\s+")
		val words = LinkedHashMap<String, MutableList<List<String>>>()
		for (raw in splitLines(cmu.readText(Charsets.UTF_8))) {
			val line = raw.substringBefore('#').trim()
			if (line.isEmpty()) continue
			val head = line.substringBefore(' ')
			val phones = if (' ' in line) line.substringAfter(' ').trim() else ""
			val word = variant.replace(head, "")
			words.getOrPut(word) { ArrayList() }.add(if (phones.isEmpty()) emptyList() else phones.split(space))
		}
		// phonetics.Phonetics.load_usage (a rank past 0xFFFE is left out; the list has 50 000 lines)
		val rank = HashMap<String, Int>()
		for ((i, line) in splitLines(usage.readText(Charsets.UTF_8)).withIndex()) {
			val word = line.substringBefore(' ')
			if (word.isNotEmpty() && word !in rank && i < 0xFFFF) rank[word] = i
		}

		val phoneTable = words.values.flatten().flatten().toSortedSet().toList()
		check(phoneTable.size < 256) { "too many phones" }
		val code = phoneTable.withIndex().associate { (i, p) -> p to i }
		val keys = (words.keys + rank.keys).map { it to it.toByteArray(Charsets.UTF_8) }.filter { it.second.size in 1..255 }
			.sortedWith { a, b -> java.util.Arrays.compareUnsigned(a.second, b.second) }

		outDir.mkdirs()
		val dict = File(outDir, "dict.bin")
		java.io.DataOutputStream(java.io.BufferedOutputStream(dict.outputStream(), 1 shl 16)).use { out ->
			out.write("RHY1".toByteArray())
			out.writeByte(phoneTable.size)
			for (p in phoneTable) {
				out.writeByte(p.length)
				out.write(p.toByteArray(Charsets.US_ASCII))
			}
			out.writeInt(keys.size)
			for ((_, bytes) in keys) out.writeByte(bytes.size)
			for ((_, bytes) in keys) out.write(bytes)
			for ((word, _) in keys) out.writeShort(rank[word] ?: 0xFFFF)
			val prons = keys.map { (word, _) -> words[word].orEmpty() }
			for (list in prons) {
				check(list.size < 256)
				out.writeByte(list.size)
			}
			out.writeInt(prons.sumOf { it.size })
			for (list in prons) for (p in list) {
				check(p.size < 256)
				out.writeByte(p.size)
			}
			out.writeInt(prons.sumOf { list -> list.sumOf { it.size } })
			for (list in prons) for (p in list) for (phone in p) out.writeByte(code.getValue(phone))
		}

		File(outDir, "NOTICE.txt").writeText(
			"""
			Rhymes uses these word lists:

			CMU Pronouncing Dictionary (cmudict.dict, https://github.com/cmusphinx/cmudict)
			Copyright (C) 1993-2015 Carnegie Mellon University. All rights reserved.
			Redistribution and use in source and binary forms, with or without
			modification, are permitted provided that the following conditions are met:
			1. Redistributions of source code must retain the above copyright notice,
			   this list of conditions and the following disclaimer.
			2. Redistributions in binary form must reproduce the above copyright notice,
			   this list of conditions and the following disclaimer in the documentation
			   and/or other materials provided with the distribution.
			THIS SOFTWARE IS PROVIDED BY CARNEGIE MELLON UNIVERSITY "AS IS" AND ANY
			EXPRESSED OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
			WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
			DISCLAIMED. IN NO EVENT SHALL CARNEGIE MELLON UNIVERSITY NOR ITS EMPLOYEES BE
			LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
			CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE
			GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION)
			HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT
			LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT
			OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.

			FrequencyWords, en_50k (https://github.com/hermitdave/FrequencyWords)
			Copyright (c) 2016 Hermit Dave. Word lists made from OpenSubtitles 2018
			(http://opus.nlpl.eu/OpenSubtitles2018.php), licensed under the
			Creative Commons Attribution-ShareAlike 4.0 licence
			(https://creativecommons.org/licenses/by-sa/4.0/). Only the order of the
			words is used here.

			English thesaurus th_en_US_v2 (LibreOffice dictionaries,
			https://github.com/LibreOffice/dictionaries/tree/master/en), fetched on
			first use, made from WordNet.
			WordNet Copyright 2005 by Princeton University. All rights reserved.
			Permission to use, copy, modify and distribute this software and database
			and its documentation for any purpose and without fee or royalty is hereby
			granted, provided that you agree to comply with the following copyright
			notice and statements, including the disclaimer, and that the same appear on
			ALL copies of the software, database and documentation, including
			modifications that you make for internal use or for distribution.
			THIS SOFTWARE AND DATABASE IS PROVIDED "AS IS" AND PRINCETON UNIVERSITY MAKES
			NO REPRESENTATIONS OR WARRANTIES, EXPRESS OR IMPLIED. BY WAY OF EXAMPLE, BUT
			NOT LIMITATION, PRINCETON UNIVERSITY MAKES NO REPRESENTATIONS OR WARRANTIES OF
			MERCHANTABILITY OR FITNESS FOR ANY PARTICULAR PURPOSE OR THAT THE USE OF THE
			LICENSED SOFTWARE, DATABASE OR DOCUMENTATION WILL NOT INFRINGE ANY THIRD PARTY
			PATENTS, COPYRIGHTS, TRADEMARKS OR OTHER RIGHTS.
			The name of Princeton University or Princeton may not be used in advertising
			or publicity pertaining to distribution of the software and/or database.
			Title to copyright in this software, database and any associated
			documentation shall at all times remain with Princeton University.
			""".trimIndent() + "\n"
		)
	}
}

// the JVM tests read the same asset
val rhymesDictFile = File(rhymesAssets, "rhymes/dict.bin").absolutePath
tasks.withType<Test>().configureEach {
	dependsOn("rhymesDict")
	systemProperty("rhymes.dict", rhymesDictFile)
}
