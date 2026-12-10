package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 5: GET /api/books/search. Every parameter is optional and a blank one counts as missing.
 * Title and author name match a part, ignoring case; genre matches exactly. Filters combine with AND.
 */
class Task5SearchCheck extends CheckBase {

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
        assertThat(ids(search("?title=&genre=&authorName="))).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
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
        assertThat(items(search("?title=no-such-book"))).isEmpty();
    }

    @Test
    void likeWildcardsInTheInputAreMatchedLiterally() {
        assertThat(ids(search("?title=%25"))).as("?title=%").isEmpty();
        assertThat(ids(search("?title=_"))).as("?title=_").isEmpty();
        assertThat(ids(search("?authorName=%25"))).as("?authorName=%").isEmpty();
    }

    @Test
    void aTitleWithAPercentSignIsFound() {
        long id = createBook("100% Real", "Horror", 1L);

        assertThat(ids(search("?title=100%25"))).containsExactly((int) id);
    }

    @Test
    void findsBooksAddedLater() {
        long author = insertAuthor("Stephen King");
        long id = createBook("The Shining", "Horror", author);

        assertThat(ids(search("?authorName=king"))).containsExactly((int) id);
        assertThat(ids(search("?genre=Horror"))).containsExactly((int) id);
    }

    @Test
    void resultsCarryTheAuthor() {
        assertThat(items(search("?title=1984")))
                .singleElement()
                .satisfies(book -> assertThat(book.get("author").toString()).contains("George Orwell"));
    }

}
