/*

    Copyright (C) 2026 Stanford HIVDB team

    Sierra is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Sierra is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package edu.stanford.hivdb.sars2;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.Test;

import edu.stanford.hivdb.graphql.ApiSnapshot;
import edu.stanford.hivdb.graphql.SierraSchema;
import graphql.schema.GraphQLEnumType;
import graphql.schema.GraphQLFieldDefinition;
import graphql.schema.GraphQLObjectType;
import graphql.schema.GraphQLSchema;
import graphql.schema.GraphQLTypeUtil;
import graphql.schema.GraphQLUnmodifiedType;

/**
 * Compares what API clients see with the files in `src/test/resources/expected`:
 * the schema, and answers with every field, including the susceptibility
 * summaries of Covid-DRDB and the mutation comments.
 *
 * The tests use fixed copies of the files on S3 (DRMs, a reduced Covid-DRDB
 * and mutation comments, see build.gradle) and recorded postalign output.
 * Pangolin is left out, because it needs AWS.
 *
 * After an intended change, run the tests once with UPDATE_EXPECTED=1 and
 * check the difference before the commit.
 */
public class SARS2ApiTest {

	private static final String DRDB_VERSION = "20220328-162024-slim";
	private static final String COMMENTS_VERSION = "20210406";
	private static final List<String> MUTATIONS = List.of(
		"S:K417N", "S:E484K", "S:N501Y", "S:D614G", "S:69del", "S:70del",
		"RdRP:P323L", "_3CLpro:P132H", "S:L452R", "S:T478K");

	private static final GraphQLSchema schema = SierraSchema.makeSchema(SARS2.getInstance());
	private static final ApiSnapshot snapshot = new ApiSnapshot(SARS2.getInstance(), "");

	private static String readSequence(String fileName) throws IOException {
		try (InputStream stream = SARS2ApiTest.class.getResourceAsStream("/" + fileName)) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8)
				.lines().filter(line -> !line.startsWith(">")).collect(Collectors.joining());
		}
	}

	private static String quote(List<String> values) {
		return values.stream().map(value -> "\"" + value + "\"").collect(Collectors.joining(", ", "[", "]"));
	}

	@Test
	public void testSchema() throws IOException {
		snapshot.assertSchema("schema.graphqls");
	}

	@Test
	public void testAllFieldsOfSequences() throws IOException {
		String genome = readSequence("MT568634.fas");
		snapshot.assertAnswer("sequence-analysis.json", String.format(
			"sequenceAnalysis(sequences: [" +
			"{header: \"genome\", sequence: \"%s\"}, {header: \"spike\", sequence: \"%s\"}" +
			"]) { %s }",
			genome, genome.substring(21500, 25400), selectAll("SequenceAnalysis")));
	}

	@Test
	public void testAllFieldsOfReads() throws IOException {
		snapshot.assertAnswer("sequence-reads-analysis.json", String.format(
			"sequenceReadsAnalysis(sequenceReads: [{name: \"reads\", strain: SARS2, allReads: [" +
			"{gene: S, position: 417, allCodonReads: [{codon: \"AAT\", reads: 700}, {codon: \"AAG\", reads: 300}]}, " +
			"{gene: S, position: 484, allCodonReads: [{codon: \"AAA\", reads: 990}, {codon: \"GAA\", reads: 10}]}, " +
			"{gene: S, position: 501, allCodonReads: [{codon: \"TAT\", reads: 1000}]}, " +
			"{gene: S, position: 614, allCodonReads: [{codon: \"GGT\", reads: 800}, {codon: \"GAT\", reads: 200}]}, " +
			"{gene: RdRP, position: 323, allCodonReads: [{codon: \"CTT\", reads: 500}, {codon: \"CCT\", reads: 500}]}" +
			"]}]) { %s }",
			selectAll("SequenceReadsAnalysis")));
	}

	@Test
	public void testAllFieldsOfMutations() throws IOException {
		snapshot.assertAnswer("mutations-analysis.json", String.format(
			"mutationsAnalysis(mutations: %s) { %s }", quote(MUTATIONS), selectAll("MutationsAnalysis")));
	}

	@Test
	public void testAllFieldsOfPatterns() throws IOException {
		snapshot.assertAnswer("pattern-analysis.json", String.format(
			"patternAnalysis(patterns: [%s, []], patternNames: [\"p1\", \"p2\"]) { %s }",
			quote(MUTATIONS), selectAll("MutationsAnalysis")));
	}

	@Test
	public void testRootFields() throws IOException {
		snapshot.assertAnswer("root.json", selectAll("Root"));
	}

	/** Fields of the root which have their own test, or side effects */
	private static final Set<String> SKIPPED_ROOT_FIELDS = Set.of(
		"sequenceAnalysis", "sequenceReadsAnalysis", "mutationsAnalysis", "patternAnalysis",
		"viewer", "purgeCache");

	/**
	 * Selects all fields of a type and of the types below it, like ApiSnapshot,
	 * with the arguments which the SARS2 fields require.
	 */
	private static String selectAll(String typeName) {
		return selectAll(schema.getObjectType(typeName), new HashSet<>(Set.of("Gene", "DrugClass", "Drug")));
	}

	private static String selectAll(GraphQLObjectType type, Set<String> seen) {
		boolean isFirst = seen.add(type.getName());
		if (!isFirst) {
			for (String name : List.of("name", "text")) {
				if (type.getFieldDefinition(name) != null) {
					return name;
				}
			}
		}
		List<String> fields = new ArrayList<>();
		for (GraphQLFieldDefinition field : type.getFieldDefinitions()) {
			String name = field.getName();
			if (name.equals("pangolin") || type.getName().equals("Root") && SKIPPED_ROOT_FIELDS.contains(name)) {
				continue;
			}
			GraphQLUnmodifiedType fieldType = GraphQLTypeUtil.unwrapAll(field.getType());
			if (!(fieldType instanceof GraphQLObjectType)) {
				fields.add(withArguments(field));
			}
			else if (isFirst) {
				fields.add(withArguments(field) + " { " + selectAll((GraphQLObjectType) fieldType, seen) + " }");
			}
		}
		return String.join(" ", fields);
	}

	private static String withArguments(GraphQLFieldDefinition field) {
		String name = field.getName();
		if (field.getArgument("drdbVersion") != null) {
			return name + "(drdbVersion: \"" + DRDB_VERSION + "\")";
		}
		return switch (name) {
			case "mutationComments" -> name + "(cmtVersion: \"" + COMMENTS_VERSION + "\")";
			case "histogramByCodonReads" -> name + "(codonReadsCutoffs: [16, 32])";
			case "percentile" -> name + "(p: 50)";
			case "algorithmComparison" -> name + "(algorithms: " +
				((GraphQLEnumType) schema.getType("ASIAlgorithm")).getValues().stream()
					.map(value -> value.getName()).collect(Collectors.joining(", ", "[", "]")) + ")";
			default -> name;
		};
	}

}
