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

import org.junit.Test;

import edu.stanford.hivdb.graphql.ApiSnapshot;

/**
 * Compares the GraphQL schema with `src/test/resources/expected/schema.graphqls`,
 * to find the changes which an upgrade of sierra-graphql or graphql-java makes.
 *
 * Only the schema: the answers depend on files which change on S3, such as the
 * latest DRMs. After an intended change, run this test once with
 * UPDATE_EXPECTED=1 and check the difference before the commit.
 */
public class SARS2ApiTest {

	private static final ApiSnapshot snapshot = new ApiSnapshot(SARS2.getInstance(), "");

	@Test
	public void testSchema() throws IOException {
		snapshot.assertSchema("schema.graphqls");
	}

}
