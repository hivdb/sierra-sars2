/*

    Copyright (C) 2020 Stanford HIVDB team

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

package edu.stanford.hivdb.sars2.graphql;

import static graphql.schema.FieldCoordinates.coordinates;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import org.apache.commons.lang3.tuple.Triple;

import edu.stanford.hivdb.graphql.MutationSetFetcher;
import edu.stanford.hivdb.graphql.UnsequencedRegions;
import edu.stanford.hivdb.mutations.Mutation;
import edu.stanford.hivdb.mutations.MutationSet;
import edu.stanford.hivdb.sars2.PangolinLambda;
import edu.stanford.hivdb.sars2.SARS2;
import edu.stanford.hivdb.sars2.SARS2MutationComment;
import edu.stanford.hivdb.sars2.SARS2MutationComment.SARS2BoundMutationComment;
import edu.stanford.hivdb.sars2.drdb.Antibody;
import edu.stanford.hivdb.sars2.drdb.DRDB;
import edu.stanford.hivdb.sars2.drdb.SuscSummary;
import edu.stanford.hivdb.seqreads.SequenceReads;
import edu.stanford.hivdb.sequences.AlignedSequence;
import edu.stanford.hivdb.sequences.GeneRegions;
import edu.stanford.hivdb.sequences.Sequence;
import edu.stanford.hivdb.viruses.Gene;
import edu.stanford.hivdb.viruses.VirusGraphQLExtension;
import graphql.schema.DataFetcher;
import graphql.schema.GraphQLCodeRegistry;

/**
 * The fields of SARS-CoV-2 which other viruses don't have: susceptibility data
 * from Covid-DRDB, mutation comments and Pangolin lineages. They are defined in
 * `sars2.graphqls`.
 */
public class SARS2GraphQLExtension implements VirusGraphQLExtension {

	private static final SARS2GraphQLExtension singleton = new SARS2GraphQLExtension();

	private static final List<String> ANALYSIS_TYPES = List.of(
		"SequenceAnalysis", "SequenceReadsAnalysis", "MutationsAnalysis");

	public static SARS2GraphQLExtension getInstance() { return singleton; }

	private SARS2GraphQLExtension() {}

	@Override
	public String getExtendedSchema() {
		try (InputStream stream = SARS2GraphQLExtension.class.getResourceAsStream("sars2.graphqls")) {
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@Override
	public GraphQLCodeRegistry getExtendedCodonRegistry() {
		SARS2 sars2 = SARS2.getInstance();
		GraphQLCodeRegistry.Builder registry = GraphQLCodeRegistry.newCodeRegistry()
			.dataFetcher(coordinates("SequenceAnalysis", "pangolin"), pangolinFetcher)
			.dataFetcher(coordinates("SequenceReadsAnalysis", "pangolin"), pangolinFetcher);
		// Viewer is the deprecated copy of Root
		for (String type : List.of("Root", "Viewer")) {
			registry
				.dataFetcher(coordinates(type, "antibodies"), antibodiesFetcher)
				.dataFetcher(coordinates(type, "drdbLastUpdate"), drdbLastUpdateFetcher)
				.dataFetcher(coordinates(type, "purgeCache"), purgeCacheFetcher);
		}
		for (String type : ANALYSIS_TYPES) {
			registry
				.dataFetcher(coordinates(type, "mutationComments"), mutationCommentsFetcher)
				.dataFetcher(coordinates(type, "antibodySuscSummary"),
					suscSummaryFetcher(SuscSummary::queryAntibodySuscSummary))
				.dataFetcher(coordinates(type, "convPlasmaSuscSummary"),
					suscSummaryFetcher(SuscSummary::queryConvPlasmaSuscSummary))
				.dataFetcher(coordinates(type, "vaccPlasmaSuscSummary"),
					suscSummaryFetcher(SuscSummary::queryVaccPlasmaSuscSummary));
		}
		for (String field : List.of(
			"mutations", "variantExtraMutations", "variantMissingMutations", "variantMatchingMutations"
		)) {
			registry.dataFetcher(coordinates("SuscSummary", field), new MutationSetFetcher<>(sars2, field));
		}
		return registry
			.dataFetcher(coordinates("IsolateObject", "mutations"), new MutationSetFetcher<>(sars2, "mutations"))
			.dataFetcher(coordinates("SARS2BoundMutationComment", "triggeredMutations"),
				new MutationSetFetcher<>(sars2, "triggeredMutations"))
			.build();
	}

	/** The mutations of a sequence, of sequence reads or of a list of mutations */
	@SuppressWarnings("unchecked")
	private static MutationSet<SARS2> getMutations(Object source) {
		if (source instanceof AlignedSequence) {
			return ((AlignedSequence<SARS2>) source).getMutations();
		}
		if (source instanceof SequenceReads) {
			return ((SequenceReads<SARS2>) source).getMutations();
		}
		if (source instanceof Triple && ((Triple<?, ?, ?>) source).getMiddle() instanceof MutationSet) {
			return (MutationSet<SARS2>) ((Triple<?, ?, ?>) source).getMiddle();
		}
		throw new UnsupportedOperationException();
	}

	private static DataFetcher<SuscSummary> suscSummaryFetcher(
		BiFunction<String, MutationSet<SARS2>, SuscSummary> query
	) {
		return env -> query.apply(env.getArgument("drdbVersion"), getMutations(env.getSource()));
	}

	private static final DataFetcher<List<SARS2BoundMutationComment>> mutationCommentsFetcher = env -> {
		SARS2 sars2 = SARS2.getInstance();
		Object source = env.getSource();
		MutationSet<SARS2> mutations = getMutations(source);
		// comments are only for sequenced positions
		Set<Mutation<SARS2>> sequencedMutations = new LinkedHashSet<>();
		for (Gene<SARS2> gene : sars2.getMainStrain().getGenes()) {
			GeneRegions<SARS2> unsequencedRegions = UnsequencedRegions.getFromSource(source, gene);
			sequencedMutations.addAll(
				mutations.getGeneMutationsNoSplit(gene)
				.filterByNoSplit(mut -> !mut.isUnsequenced(unsequencedRegions)));
		}
		return SARS2MutationComment.query(env.getArgument("cmtVersion"), sequencedMutations);
	};

	private static final DataFetcher<PangolinLambda> pangolinFetcher = env -> {
		Object source = env.getSource();
		Sequence sequence;
		if (source instanceof AlignedSequence) {
			sequence = ((AlignedSequence<?>) source).getInputSequence();
		}
		else if (source instanceof SequenceReads) {
			SequenceReads<?> reads = (SequenceReads<?>) source;
			sequence = new Sequence(reads.getName(), reads.getAssembledUnambiguousConsensus());
		}
		else {
			throw new UnsupportedOperationException();
		}
		PangolinLambda pangolin = new PangolinLambda(sequence);
		if (env.<Boolean>getArgument("syncFetch")) {
			pangolin.join();
		}
		return pangolin;
	};

	private static final DataFetcher<Collection<Antibody>> antibodiesFetcher = env -> {
		Collection<Antibody> antibodies = Antibody.getAllInstances(env.getArgument("drdbVersion"));
		if (!env.<Boolean>getArgument("fetchAll")) {
			antibodies = antibodies.stream().filter(ab -> ab.getVisibility()).collect(Collectors.toList());
		}
		return antibodies;
	};

	private static final DataFetcher<String> drdbLastUpdateFetcher = env ->
		DRDB.getInstance(env.getArgument("drdbVersion")).queryLastUpdate();

	private static final DataFetcher<Boolean> purgeCacheFetcher = env -> SARS2.purgeCache();

}
