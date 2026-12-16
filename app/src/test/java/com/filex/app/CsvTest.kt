package com.filex.app

import com.filex.app.core.text.Csv
import org.junit.Assert.assertEquals
import org.junit.Test

class CsvTest {
    @Test fun simple() = assertEquals(listOf(listOf("a", "b"), listOf("1", "2")), Csv.parse("a,b\n1,2\n", ','))
    @Test fun quoted() = assertEquals(listOf(listOf("x,y", "say \"hi\"", "multi\nline")), Csv.parse("\"x,y\",\"say \"\"hi\"\"\",\"multi\nline\"", ','))
    @Test fun crlfAndEmpty() = assertEquals(listOf(listOf("a", "", "c"), listOf("", "")), Csv.parse("a,,c\r\n,\r\n", ','))
    @Test fun detectsSemicolon() = assertEquals(';', Csv.detectDelimiter("a;b;c\n1;2;3\n4;5,5;6", "csv"))
    @Test fun tsv() = assertEquals('\t', Csv.detectDelimiter("a,b", "tsv"))
}
