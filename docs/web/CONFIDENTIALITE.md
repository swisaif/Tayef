# Tayef web — confidentialité (projet à valider)

> **Projet rédigé pour le propriétaire (ticket #181), à relire et valider avant toute publication.** Ce n'est pas un avis
> juridique. Chaque phrase sur les données décrit **ce que fait le serveur aujourd'hui** (code de `server/`, novembre 2026) ;
> si le serveur change, ce texte doit changer avec lui. Les passages « [À COMPLÉTER] » ne peuvent être remplis que par
> le propriétaire.

Version du [À COMPLÉTER : date].

## Français

### Qui est responsable
[À COMPLÉTER : nom du responsable du service et adresse de contact.] Le service est hébergé sur un serveur loué en Europe
([À COMPLÉTER : hébergeur et pays]).

### Ce qui est gardé, et pourquoi
| Donnée | Pourquoi | Combien de temps |
|---|---|---|
| Adresse e-mail, statut du compte (en attente, actif, refusé, suspendu), rôle, dates de demande et de décision | Vous identifier, valider le compte | Jusqu'à la suppression du compte |
| Mot de passe : **seulement son empreinte** (Argon2id), jamais le mot de passe lui-même | Vérifier votre connexion | Jusqu'à la suppression du compte |
| Sessions : **empreinte** du jeton de connexion, dates de début, de fin et de révocation | Vous garder connecté, pouvoir couper une session | Une session dure 30 jours au plus ; ses traces partent avec le compte |
| Abonnement IPTV (adresse du serveur, utilisateur, mot de passe) : **chiffré** (AES-256-GCM), la clé n'est pas dans la base ; jamais réaffiché | Lire votre contenu à votre place | Jusqu'à son remplacement, sa suppression, ou celle du compte |
| Ce que votre fournisseur annonce : date d'expiration, nombre de connexions permises, date de vérification | Vous informer, respecter ses limites | Comme l'abonnement |
| Copie du catalogue de votre abonnement (listes de chaînes, films, séries, épisodes ouverts) | Afficher le catalogue sans interroger le fournisseur à chaque page | Rafraîchie régulièrement (12 h par défaut) ; supprimée si l'abonnement change ou avec le compte |
| Reprise et favoris (contenu, position, durée, titre, affiche, dates des appareils) | Reprendre une lecture sur un autre appareil (box, navigateur) | Jusqu'à la suppression du compte |
| Box reliées : nom de l'appareil, dates de liaison et de dernière utilisation, **empreinte** du jeton | Synchroniser la box, pouvoir la délier | Jusqu'à la révocation de la box ou la suppression du compte |
| Codes de liaison d'une box : **empreintes** du code affiché, nom de l'appareil, dates | Relier la box à votre compte | Valables 10 minutes, une seule fois |
| Affiches réduites (images du catalogue, sans donnée personnelle) | Pages plus rapides | Cache limité en taille, les plus anciennes effacées d'abord |

**Ce qui n'est pas gardé** :
- Les **vidéos** : elles passent par le serveur au fil de la lecture et ne sont jamais enregistrées.
- Votre **adresse IP** : elle n'est gardée **qu'en mémoire** (jamais en base, jamais dans les journaux), pour limiter
  les essais de connexion et les demandes de compte ; elle s'efface au plus tard au redémarrage du serveur.
- Aucune statistique d'usage, aucune publicité, aucun traceur. Le service n'envoie aucun e-mail.

**Journaux techniques** : pour chaque requête, la méthode, le chemin sans paramètres et le code de réponse. Ni adresse
IP, ni e-mail, ni identifiant d'abonnement. Leur taille est limitée : les plus anciens sont effacés.

**Sauvegardes** : une copie **chiffrée** de la base est faite chaque nuit. La clé qui permet de la lire n'est pas sur le
serveur. Les copies quotidiennes sont gardées 7 jours, celle du dimanche 4 semaines. Une donnée supprimée peut donc
rester au plus 4 semaines dans une sauvegarde.

### Cookie
Un seul cookie : celui de la session de connexion, indispensable au service. Il est protégé (inaccessible aux scripts,
envoyé seulement en https, jamais à un autre site). Aucun autre cookie, aucun traceur.

### Qui d'autre reçoit des données
- **Votre fournisseur IPTV** : le serveur l'interroge à votre place avec **votre** abonnement (vérification, catalogue,
  vidéo). Il voit l'adresse du serveur Tayef, pas la vôtre. Ses propres conditions s'appliquent.
- **L'hébergeur** du serveur ([À COMPLÉTER]), qui ne fait que l'héberger.
- Personne d'autre : aucune donnée n'est vendue ni partagée.

### Vos droits
Vous pouvez demander l'**accès** à vos données, leur **correction**, leur **suppression**, leur **copie** (portabilité)
et vous **opposer** à leur traitement, en écrivant à [À COMPLÉTER : adresse de contact].

La **suppression du compte** efface le compte et tout ce qui lui est lié : abonnement, sessions, box reliées, reprise,
favoris, copie du catalogue. Il ne reste que la trace dans les sauvegardes, 4 semaines au plus.

Vous pouvez aussi saisir l'autorité de protection des données : [À COMPLÉTER : par exemple la CNIL en France, l'INPDP
en Tunisie].

---

## العربية

> **مسودّة مترجمة، تحتاج إلى مراجعة من قارئ عربي قبل النشر.**

الإصدار بتاريخ [يُستكمل: التاريخ].

### المسؤول
[يُستكمل: اسم المسؤول عن الخدمة وعنوان التواصل.] الخدمة مستضافة على خادم مستأجر في أوروبا ([يُستكمل: المستضيف والبلد]).

### ما يُحفظ ولماذا
| البيانات | السبب | المدّة |
|---|---|---|
| البريد الإلكتروني، حالة الحساب (قيد الانتظار، مفعّل، مرفوض، معلّق)، الدور، تاريخ الطلب والقرار | التعرّف عليك وقبول الحساب | حتى حذف الحساب |
| كلمة المرور: **بصمتها فقط** (Argon2id)، لا كلمة المرور نفسها أبدًا | التحقّق من دخولك | حتى حذف الحساب |
| الجلسات: **بصمة** رمز الدخول، وتواريخ البداية والنهاية والإلغاء | إبقاؤك متّصلًا وإمكانية قطع جلسة | تدوم الجلسة 30 يومًا على الأكثر، وتُحذف آثارها مع الحساب |
| اشتراك IPTV (عنوان الخادم، اسم المستخدم، كلمة المرور): **مشفّر** (AES-256-GCM)، ومفتاح التشفير ليس في قاعدة البيانات، ولا يُعرض مجدّدًا أبدًا | تشغيل محتواك نيابةً عنك | حتى استبداله أو حذفه أو حذف الحساب |
| ما يعلنه مزوّدك: تاريخ الانتهاء، عدد الاتّصالات المسموح بها، تاريخ التحقّق | إعلامك واحترام حدوده | مثل الاشتراك |
| نسخة من فهرس اشتراكك (قوائم القنوات والأفلام والمسلسلات والحلقات المفتوحة) | عرض الفهرس دون سؤال المزوّد في كلّ صفحة | تُحدَّث بانتظام (كلّ 12 ساعة افتراضيًا)، وتُحذف إذا تغيّر الاشتراك أو مع الحساب |
| الاستئناف والمفضّلة (المحتوى، الموضع، المدّة، العنوان، الملصق، تواريخ الأجهزة) | استئناف المشاهدة على جهاز آخر (الجهاز التلفزيوني أو المتصفّح) | حتى حذف الحساب |
| الأجهزة المرتبطة: اسم الجهاز، تاريخ الربط وآخر استعمال، **بصمة** الرمز | مزامنة الجهاز وإمكانية فكّ ربطه | حتى إلغاء الجهاز أو حذف الحساب |
| رموز ربط الجهاز: **بصمات** الرمز المعروض، اسم الجهاز، التواريخ | ربط الجهاز بحسابك | صالحة 10 دقائق، ولمرّة واحدة |
| ملصقات مصغّرة (صور الفهرس، بلا بيانات شخصية) | صفحات أسرع | ذاكرة مؤقّتة محدودة الحجم، يُمحى الأقدم أوّلًا |

**ما لا يُحفظ**:
- **الفيديوهات**: تمرّ عبر الخادم أثناء المشاهدة ولا تُسجَّل أبدًا.
- **عنوان IP الخاصّ بك**: لا يُحفظ **إلّا في الذاكرة** (أبدًا في قاعدة البيانات ولا في السجلّات)، للحدّ من محاولات الدخول وطلبات الحساب، ويُمحى على الأكثر عند إعادة تشغيل الخادم.
- لا إحصاءات استعمال، ولا إعلانات، ولا أدوات تتبّع. ولا ترسل الخدمة أيّ بريد إلكتروني.

**السجلّات التقنية**: لكلّ طلب، الطريقة والمسار دون معاملات ورمز الاستجابة. لا عنوان IP، ولا بريد إلكتروني، ولا بيانات اشتراك. حجمها محدود ويُمحى الأقدم.

**النسخ الاحتياطية**: تُؤخذ كلّ ليلة نسخة **مشفّرة** من قاعدة البيانات، ومفتاح قراءتها ليس على الخادم. تُحفظ النسخ اليومية 7 أيّام، ونسخة يوم الأحد 4 أسابيع. قد تبقى بيانات محذوفة 4 أسابيع على الأكثر في نسخة احتياطية.

### ملفّ تعريف الارتباط (الكوكي)
ملفّ واحد فقط: ملفّ جلسة الدخول، وهو ضروري للخدمة. وهو محميّ (لا تصل إليه البرامج النصّية، ويُرسل عبر https فقط، ولا يُرسل أبدًا إلى موقع آخر). لا ملفّات أخرى ولا أدوات تتبّع.

### من يتلقّى بيانات أيضًا
- **مزوّد IPTV الخاصّ بك**: يتّصل به الخادم نيابةً عنك باشتراكك **أنت** (التحقّق، الفهرس، الفيديو). يرى عنوان خادم «طيف» لا عنوانك. وتنطبق شروطه الخاصّة.
- **مستضيف** الخادم ([يُستكمل])، الذي يقتصر دوره على الاستضافة.
- لا أحد غيرهما: لا تُباع أيّ بيانات ولا تُشارك.

### حقوقك
يمكنك طلب **الاطّلاع** على بياناتك و**تصحيحها** و**حذفها** والحصول على **نسخة** منها (قابلية النقل) و**الاعتراض** على معالجتها، بالكتابة إلى [يُستكمل: عنوان التواصل].

**حذف الحساب** يمحو الحساب وكلّ ما يرتبط به: الاشتراك، الجلسات، الأجهزة المرتبطة، الاستئناف، المفضّلة، نسخة الفهرس. لا يبقى إلّا أثره في النسخ الاحتياطية، 4 أسابيع على الأكثر.

يمكنك أيضًا التوجّه إلى سلطة حماية البيانات: [يُستكمل: مثلًا CNIL في فرنسا، أو الهيئة الوطنية لحماية المعطيات الشخصية INPDP في تونس].
