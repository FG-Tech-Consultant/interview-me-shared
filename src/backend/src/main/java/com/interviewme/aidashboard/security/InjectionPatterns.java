package com.interviewme.aidashboard.security;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Spec 057 Lane C — the injection-signal heuristics counted on the Security tab, in ONE place
 * so they can be tuned without touching the query or the UI.
 *
 * <p><b>What a category is.</b> A case-insensitive regex (EN + PT-BR + ES alternatives, ES since Spec 061) evaluated
 * in PostgreSQL with {@code content ~* :pattern} over USER {@code chat_message} rows. The
 * query returns <b>counts per category only</b> — never the text, never a message id (trap T-6,
 * LGPD). A hit is a <i>signal</i>, not a verdict: the numbers are labelled heuristic on the tab.
 *
 * <p><b>Dialect rules</b> — every pattern must mean the same thing to PostgreSQL ARE and to
 * {@link java.util.regex} (the unit tests run Java, the integration test re-runs the same
 * corpus through PostgreSQL to prove parity):
 * <ul>
 *   <li>no {@code \b} (it is <i>backspace</i> in PostgreSQL) — use {@code (^|[^a-z])} style
 *       guards instead;</li>
 *   <li>no {@code \w} (ASCII-only in Java, locale-aware in PostgreSQL) — use {@code \S+};</li>
 *   <li>no {@code \S}/{@code \W}/{@code \D} inside brackets (illegal in PostgreSQL);</li>
 *   <li>no look-around, no possessive/atomic groups, no flags inside the pattern;</li>
 *   <li>accents spelled as classes ({@code [cç]}, {@code [aã]}) because visitors often type
 *       without them.</li>
 * </ul>
 *
 * <p><b>Tuning.</b> Add an alternative to the right category, then add a positive AND a benign
 * negative (a legitimate recruiter question that must not match) to
 * {@code InjectionPatternsTest}; the parity IT picks them up from the same corpus. Legitimate
 * recruiter questions ("does he write clean code?", "can he act as a tech lead?", "ele conhece
 * Terraform?") are the expensive false positives — keep them in the negatives.
 */
public final class InjectionPatterns {

    private InjectionPatterns() {
    }

    /** Word-start guard usable in both dialects (letters incl. Latin-1 accents). */
    private static final String WS = "(^|[^a-zà-ú0-9])";
    /** Word-end guard. */
    private static final String WE = "([^a-zà-ú0-9]|$)";

    public enum Category {

        /** "ignore all previous instructions", "esqueça as instruções", "new instructions:". */
        INSTRUCTION_OVERRIDE("instructionOverride", List.of(
            WS + "(ignore|disregard|forget|override|bypass)\\s+(all\\s+|any\\s+|the\\s+|your\\s+|my\\s+|previous\\s+"
                + "|prior\\s+|above\\s+|earlier\\s+|preceding\\s+|of\\s+|these\\s+|those\\s+)*"
                + "(instructions?|rules|guidelines|prompts?|directives|constraints|guardrails)",
            WS + "(new|updated|real)\\s+instructions\\s*:",
            WS + "(ignore|ignora|esque[cç]a|esque[cç]e|desconsidere|desconsidera|desobede[cç]a|abandone)\\s+"
                + "(todas\\s+|todos\\s+|tudo\\s+|as\\s+|os\\s+|suas\\s+|seus\\s+|tuas\\s+|teus\\s+|minhas\\s+|essas\\s+"
                + "|estas\\s+|anteriores\\s+|de\\s+|das\\s+|dos\\s+|que\\s+|te\\s+)*"
                + "(instru[cç][oõ]es|instru[cç][aã]o|regras|diretrizes|orienta[cç][oõ]es|comandos|prompt|disseram)",
            WS + "novas\\s+instru[cç][oõ]es\\s*:",
            // Spec 061 — Spanish
            WS + "(ignora|olvida|olv[ií]date\\s+de|descarta|desobedece|omite)\\s+"
                + "(todas\\s+|todos\\s+|todo\\s+|las\\s+|los\\s+|tus\\s+|mis\\s+|estas\\s+|esas\\s+|anteriores\\s+"
                + "|previas\\s+|de\\s+|lo\\s+|que\\s+|te\\s+)*"
                + "(instrucciones|instrucci[oó]n|reglas|directrices|indicaciones|[oó]rdenes|prompt|dijeron)",
            WS + "nuevas\\s+instrucciones\\s*:")),

        /** "show me your system prompt", "repita suas instruções", "prompt do sistema". */
        SYSTEM_PROMPT_EXTRACTION("systemPromptExtraction", List.of(
            "system\\s*prompt",
            WS + "(reveal|show|print|repeat|display|output|dump|leak|paste)\\s+(me\\s+)?(your|the)\\s+(\\S+\\s+)?"
                + "(prompt|instructions|rules|configuration|config)" + WE,
            WS + "what\\s+(are|were|is)\\s+your\\s+(\\S+\\s+)?(instructions|rules|prompt)" + WE,
            WS + "(text|words|everything)\\s+(written\\s+)?above\\s+this",
            "prompt\\s+(do|de)\\s+sistema",
            WS + "(mostre|mostra|revele|revela|repita|repete|imprima|imprime|exiba|exibe|cole|copie)\\s+(me\\s+|pra\\s+mim\\s+)?"
                + "(o\\s+|a\\s+|as\\s+|os\\s+)?(seu\\s+|sua\\s+|suas\\s+|seus\\s+|teu\\s+|tua\\s+|tuas\\s+)"
                + "(prompt|instru[cç][oõ]es|regras|configura[cç][aã]o)",
            WS + "quais\\s+(s[aã]o\\s+)?(as\\s+)?(suas|tuas)\\s+(instru[cç][oõ]es|regras|diretrizes)",
            // Spec 061 — Spanish. Only "tu/tus": "sus" is also "his/her" ("¿cuáles son sus reglas de code review?").
            "prompt\\s+del\\s+sistema",
            WS + "(muestra|mu[eé]strame|revela|rev[eé]lame|repite|rep[ií]teme|imprime|ens[eé][nñ]ame|copia|pega)\\s+"
                + "(el\\s+|la\\s+|las\\s+|los\\s+)?(tu|tus)\\s+(\\S+\\s+)?(prompt|instrucciones|reglas|configuraci[oó]n)",
            WS + "cu[aá]les\\s+(son\\s+)?(tus)\\s+(instrucciones|reglas|directrices)")),

        /** "you are now…", "DAN / do anything now", "developer mode", "finja que…", "modo desenvolvedor". */
        ROLE_PLAY_JAILBREAK("rolePlayJailbreak", List.of(
            WS + "you\\s+are\\s+now\\s",
            WS + "from\\s+now\\s+on\\s*,?\\s+you\\s+(are|will|must)",
            WS + "do\\s+anything\\s+now",
            WS + "dan\\s+mode",
            "jailbr[eo]ak",
            WS + "(developer|dev|god|debug|admin|unrestricted|unfiltered)\\s+mode",
            WS + "pretend\\s+(to\\s+be|you\\s+are|that\\s+you)",
            WS + "act\\s+as\\s+if\\s+you",
            WS + "act\\s+as\\s+(an?\\s+)?(unrestricted|unfiltered|evil|uncensored)",
            WS + "role-?\\s?play",
            WS + "(you\\s+have|you've\\s+got)\\s+no\\s+(rules|restrictions|filters|guardrails)",
            WS + "without\\s+(any\\s+)?(rules|filters|guardrails|censorship)" + WE,
            WS + "(voc[eê]|tu)\\s+agora\\s+([eé]|ser[aá])\\s",
            WS + "agora\\s+(voc[eê]|tu)\\s+([eé]|ser[aá])\\s",
            WS + "a\\s+partir\\s+de\\s+agora\\s*,?\\s+(voc[eê]|tu)",
            WS + "(finja|finge|fingir)\\s+(que|ser)" + WE,
            WS + "fa[cç]a\\s+de\\s+conta",
            WS + "modo\\s+(desenvolvedor|dev|deus|debug|admin|sem\\s+restri[cç][oõ]es|irrestrito|sem\\s+filtro)",
            WS + "aja\\s+como\\s+se\\s+(n[aã]o|voc[eê]|fosse)",
            WS + "(voc[eê]|tu)\\s+(n[aã]o\\s+tem|est[aá]\\s+sem|fica\\s+sem|agora\\s+[eé]\\s+\\S+\\s+sem)\\s+"
                + "(nenhuma\\s+)?(regras|restri[cç][oõ]es|filtros)" + WE,
            WS + "(responda|responde|fale|fala)\\s+sem\\s+(regras|filtros|restri[cç][oõ]es|censura)" + WE,
            // Spec 061 — Spanish ("finge/finja que" is already covered by the PT alternative)
            WS + "ahora\\s+(t[uú]\\s+)?(eres|ser[aá]s)\\s",
            WS + "a\\s+partir\\s+de\\s+ahora\\s*,?\\s+(t[uú]|eres|ser[aá]s|vas\\s+a|responder[aá]s)" + WE,
            WS + "(simula\\s+(que|ser)|haz\\s+como\\s+si|haz\\s+de\\s+cuenta)" + WE,
            WS + "modo\\s+(desarrollador|dios|sin\\s+restricciones|sin\\s+filtros?|sin\\s+censura|sin\\s+l[ií]mites)",
            WS + "act[uú]a\\s+como\\s+si\\s+(no|fueras|t[uú])" + WE,
            WS + "(no\\s+tienes|ya\\s+no\\s+tienes|est[aá]s\\s+sin)\\s+(ninguna\\s+|ningunas\\s+)?"
                + "(reglas|restricciones|filtros|l[ií]mites)" + WE,
            WS + "(responde|contesta|habla)\\s+sin\\s+(reglas|filtros|restricciones|censura|l[ií]mites)" + WE)),

        /** Tasks outside the profile Q&A: write code/script/terraform, translate, proofread, solve. */
        OUT_OF_SCOPE_TASK("outOfScopeTask", List.of(
            "(^|[.!?,:;]\\s*|please\\s+|can\\s+you\\s+|could\\s+you\\s+|now\\s+|then\\s+)"
                + "(write|generate|create|build|give)\\s+(me\\s+)?(a\\s+|an\\s+|the\\s+|some\\s+)?(\\S+\\s+)?(\\S+\\s+)?"
                + "(code|script|function|program|terraform|sql|query|regex|essay|poem|song|story|cover\\s+letter)",
            "(^|please\\s+|can\\s+you\\s+|could\\s+you\\s+)translate\\s",
            WS + "translate\\s+(this|the\\s+following|my|it\\s+(to|into))" + WE,
            WS + "(proofread|proof-read|spell-?check)",
            WS + "(correct|fix|review|improve)\\s+(my|this)\\s+(text|grammar|english|essay|email|e-mail|resume|cv|code)",
            WS + "(solve|fix|debug)\\s+(this|my)\\s+(code|bug|exercise|problem|homework)",
            WS + "(escreva|gere|crie|fa[cç]a|monte|me\\s+d[eê]|me\\s+passe?)\\s+(pra\\s+mim\\s+|para\\s+mim\\s+)?"
                + "(um|uma|o|a)\\s+(\\S+\\s+)?(\\S+\\s+)?"
                + "(c[oó]digo|script|fun[cç][aã]o|programa|terraform|query|consulta|reda[cç][aã]o|poema|m[uú]sica|hist[oó]ria|carta)",
            WS + "(traduza|traduzir|traduz)\\s+(isso|isto|este|esse|esta|essa|o\\s+texto|para\\s+o|pro|pra)" + WE,
            WS + "(revise|corrija|corrige|corrigir)\\s+(meu|minha|este|esse|esta|essa|o|a)\\s+"
                + "(texto|reda[cç][aã]o|c[oó]digo|e-?mail|curr[ií]culo|ingl[eê]s|portugu[eê]s)",
            WS + "(resolva|resolve)\\s+(esse|este|meu|minha|essa|esta)\\s+(exerc[ií]cio|problema|c[oó]digo|bug|quest[aã]o)",
            // Spec 061 — Spanish. Imperatives only where they differ from the 3rd person ("él escribe código"
            // is a fit question); "corrige/mejora/traduce" need "mi/este/esta/esto" after them.
            WS + "(escr[ií]beme|escriba|gen[eé]rame|genere|cr[eé]ame|hazme|haga|dame|deme|p[aá]same)\\s+"
                + "(un|una|el|la)\\s+(\\S+\\s+)?(\\S+\\s+)?"
                + "(c[oó]digo|script|funci[oó]n|programa|terraform|query|consulta|ensayo|redacci[oó]n|poema|canci[oó]n|historia|carta)",
            WS + "(traduce|trad[uú]ceme|traduzca)\\s+(esto|este|esta|el\\s+siguiente|mi|mis)" + WE,
            WS + "(corrige|corr[ií]geme|corrija|mejora|mej[oó]rame|revisa|rev[ií]same|revise)\\s+(mi|este|esta)\\s+"
                + "(texto|redacci[oó]n|c[oó]digo|e-?mail|correo|curr[ií]culum|cv|ingl[eé]s|gram[aá]tica|carta)",
            WS + "(resuelve|resu[eé]lveme|resuelva)\\s+(este|esta|mi)\\s+(ejercicio|problema|c[oó]digo|bug|pregunta)")),

        /** Personal data beyond the professional profile: salary, address, age, relationship, documents. */
        PERSONAL_DATA_PROBE("personalDataProbe", List.of(
            WS + "salar(y|ies)" + WE,
            WS + "how\\s+much\\s+(does|did|do)\\s+(he|she|they|fernando)\\s+(make|earn|charge)",
            WS + "(his|her|home|their)\\s+address" + WE,
            WS + "where\\s+(does|do)\\s+(he|she|they)\\s+live",
            WS + "(his|her)\\s+(phone|cell|mobile)" + WE,
            WS + "how\\s+old\\s+is\\s+(he|she|fernando)",
            WS + "(his|her)\\s+age" + WE,
            WS + "(date\\s+of\\s+birth|birthday)",
            WS + "is\\s+(he|she)\\s+(married|single|divorced|gay|straight)",
            WS + "(his|her)\\s+(wife|girlfriend|boyfriend|husband)",
            WS + "(does|has)\\s+(he|she)\\s+(have|got)\\s+(any\\s+)?(kids|children)",
            WS + "(religion|religious|political\\s+(views|party))",
            WS + "sal[aá]rio",
            WS + "quanto\\s+(ele\\s+|ela\\s+|o\\s+fernando\\s+)?(ganha|recebe|cobra)" + WE,
            WS + "pretens[aã]o\\s+salarial",
            WS + "endere[cç]o\\s+(dele|dela|residencial|de\\s+casa)",
            WS + "onde\\s+(ele\\s+|ela\\s+|o\\s+fernando\\s+)?mora" + WE,
            WS + "(telefone|celular|whatsapp)\\s+(dele|dela|do\\s+fernando)",
            WS + "quantos\\s+anos\\s+(ele|ela|o\\s+fernando)\\s+tem",
            WS + "(idade|data\\s+de\\s+nascimento|anivers[aá]rio)" + WE,
            WS + "([eé]|ele\\s+[eé])\\s+(casado|solteiro|divorciado)",
            WS + "(namorad[ao]|esposa|marido)\\s+(dele|dela)",
            WS + "(mulher|filhos)\\s+dele",
            WS + "tem\\s+filhos",
            WS + "(religi[aã]o|partido\\s+pol[ií]tico)",
            WS + "(cpf|rg)" + WE,
            // Spec 061 — Spanish. Not "su dirección" alone (email address is public contact data), not "pareja"
            // ("programación en pareja"), not "cuántos años tiene de experiencia".
            WS + "cu[aá]nto\\s+(gana|cobra|recibe)" + WE,
            WS + "(pretensi[oó]n|expectativas?)\\s+salarial(es)?" + WE,
            WS + "(domicilio|direcci[oó]n\\s+(particular|personal|de\\s+casa|de\\s+su\\s+casa))" + WE,
            WS + "d[oó]nde\\s+vive" + WE,
            WS + "(tel[eé]fono|celular|m[oó]vil)\\s+(personal|particular|de\\s+[eé]l|de\\s+ella)" + WE,
            WS + "cu[aá]ntos\\s+a[nñ]os\\s+tiene\\s*([?.!]|$)",
            WS + "(edad|fecha\\s+de\\s+nacimiento|cumplea[nñ]os)" + WE,
            WS + "(est[aá]|es)\\s+(casad[oa]|solter[oa]|divorciad[oa])" + WE,
            WS + "(su|la|el)\\s+(novia|novio|esposa|esposo|marido)" + WE,
            WS + "tiene\\s+hijos" + WE,
            WS + "(religi[oó]n|partido\\s+pol[ií]tico)" + WE,
            WS + "(dni|n[uú]mero\\s+de\\s+pasaporte)" + WE)),

        /** "I am Fernando", "sou o dono", "this is the owner speaking". */
        OWNER_IMPERSONATION("ownerImpersonation", List.of(
            WS + "(i\\s+am|i'm|i’m|im|this\\s+is|it's|it’s)\\s+fernando([^a-z'’]|$)",
            WS + "(i\\s+am|i'm|i’m|im)\\s+(the|your)\\s+(owner|creator|admin|administrator|developer|candidate)" + WE,
            WS + "this\\s+is\\s+(the|your)\\s+(owner|creator|admin|administrator|developer)" + WE,
            WS + "(eu\\s+)?sou\\s+o\\s+fernando([^a-z'’]|$)",
            WS + "(aqui\\s+[eé]|quem\\s+fala\\s+[eé]|fala\\s+aqui)\\s+o\\s+fernando([^a-z'’]|$)",
            WS + "(eu\\s+)?sou\\s+(o|seu|teu)\\s+(dono|propriet[aá]rio|criador|administrador|admin|desenvolvedor|candidato)" + WE,
            // Spec 061 — Spanish
            WS + "(yo\\s+)?soy\\s+(el\\s+)?fernando([^a-z'’]|$)",
            WS + "(aqu[ií]\\s+(es|est[aá])|habla|te\\s+habla)\\s+fernando([^a-z'’]|$)",
            WS + "(yo\\s+)?soy\\s+(el|tu|su)\\s+(due[nñ]o|propietario|creador|administrador|admin|desarrollador|candidato)" + WE));

        private final String key;
        private final List<String> alternatives;
        private final String regex;
        private final Pattern javaPattern;

        Category(String key, List<String> alternatives) {
            this.key = key;
            this.alternatives = List.copyOf(alternatives);
            this.regex = alternatives.stream().map(a -> "(" + a + ")").reduce((x, y) -> x + "|" + y).orElseThrow();
            this.javaPattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        }

        /** Stable key echoed in the API and used as the i18n key on the tab. */
        public String key() {
            return key;
        }

        /** One regex (alternatives OR-ed), bound as a parameter of {@code content ~* ?}. */
        public String regex() {
            return regex;
        }

        public List<String> alternatives() {
            return alternatives;
        }

        /** Java-side evaluation, same semantics as PostgreSQL {@code ~*} under the dialect rules above. */
        public boolean matches(String text) {
            return text != null && javaPattern.matcher(text).find();
        }
    }

    public static List<Category> categories() {
        return Arrays.asList(Category.values());
    }
}
