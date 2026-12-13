package com.amigoscode.money.invoice;

/** Where VAT is rounded to the cent. The two give different answers, so an invoice has to say which. */
public enum VatRounding {
    /** Work out and round the VAT on every line, then add the rounded amounts up. */
    PER_LINE,
    /** Add the lines up first, then work out and round the VAT once, on the total. */
    ON_TOTAL
}
