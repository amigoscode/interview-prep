package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 5: GET /api/books/search?title=&genre=&authorName=. */
class Task5SearchTest extends ApiTestBase {

    private Response search(String query) {
        Response response = get("/api/books/search" + query);
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return response;
    }

    @Test
    void noParametersReturnsEveryBook() {
        assertThat(ids(search(""))).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
    }

    @Test
    void blankParametersAreIgnored() {
        assertThat(ids(search("?title=&genre=&authorName="))).hasSize(10);
    }

    @Test
    void titleMatchesPartOfTheTitle() {
        assertThat(ids(search("?title=potter"))).containsExactlyInAnyOrder(3, 4);
    }

    @Test
    void titleIgnoresCase() {
        assertThat(ids(search("?title=POTTER"))).containsExactlyInAnyOrder(3, 4);
        assertThat(ids(search("?title=dUnE"))).containsExactlyInAnyOrder(7, 8);
    }

    @Test
    void titleMatchesInTheMiddleOfAWord() {
        assertThat(ids(search("?title=ensib"))).containsExactly(10);
    }

    @Test
    void genreMatchesExactly() {
        assertThat(ids(search("?genre=Fantasy"))).containsExactlyInAnyOrder(3, 4);
        assertThat(ids(search("?genre=Science%20Fiction"))).containsExactlyInAnyOrder(7, 8);
    }

    @Test
    void genreDoesNotMatchPartOfAGenre() {
        assertThat(ids(search("?genre=Fant"))).isEmpty();
        assertThat(ids(search("?genre=Fiction"))).containsExactlyInAnyOrder(5, 6);
    }

    @Test
    void genreIsCaseSensitiveBecauseItIsExact() {
        assertThat(ids(search("?genre=fantasy"))).isEmpty();
    }

    @Test
    void authorNameMatchesPartOfTheNameIgnoringCase() {
        assertThat(ids(search("?authorName=orwell"))).containsExactlyInAnyOrder(1, 2);
        assertThat(ids(search("?authorName=AUST"))).containsExactlyInAnyOrder(9, 10);
    }

    @Test
    void filtersCombineWithAnd() {
        assertThat(ids(search("?title=dune&authorName=herbert"))).containsExactlyInAnyOrder(7, 8);
        assertThat(ids(search("?title=harry&genre=Fantasy&authorName=rowling"))).containsExactlyInAnyOrder(3, 4);
        assertThat(ids(search("?title=dune&genre=Romance"))).isEmpty();
        assertThat(ids(search("?genre=Fantasy&authorName=orwell"))).isEmpty();
    }

    @Test
    void noMatchReturnsAnEmptyList() {
        Response response = search("?title=no-such-book");

        assertThat(items(response)).isEmpty();
        assertThat(response.body()).isEqualTo("[]");
    }

    @Test
    void likeWildcardsInTheInputAreMatchedLiterally() {
        assertThat(ids(search("?title=%25"))).isEmpty();
        assertThat(ids(search("?title=_"))).isEmpty();
        assertThat(ids(search("?authorName=%25"))).isEmpty();
    }

    @Test
    void aTitleWithAPercentSignIsFound() {
        long id = createBook("100% Real", "Horror", 1L);

        assertThat(ids(search("?title=100%25"))).containsExactly((int) id);
    }

    @Test
    void findsBooksCreatedThroughTheApi() {
        long author = createAuthor("Stephen King");
        long id = createBook("The Shining", "Horror", author);

        assertThat(ids(search("?authorName=king"))).containsExactly((int) id);
        assertThat(ids(search("?genre=Horror"))).containsExactly((int) id);
    }

    @Test
    void resultsCarryTheAuthor() {
        Response response = search("?title=1984");

        assertThat(response.<String>read("$[0].author.name")).isEqualTo("George Orwell");
    }

}
