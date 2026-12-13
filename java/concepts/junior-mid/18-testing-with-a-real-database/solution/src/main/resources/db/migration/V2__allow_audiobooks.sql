-- Format.AUDIOBOOK was added to the Java enum. The database has to accept it too.
alter table book drop constraint book_format_check;
alter table book add constraint book_format_check
    check (format in ('PAPERBACK', 'HARDCOVER', 'EBOOK', 'AUDIOBOOK'));
