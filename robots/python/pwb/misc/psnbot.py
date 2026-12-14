#!/usr/bin/python
# -*- coding: utf-8 -*-
"""Implementation of the bot that is proposing pages for deletion

Run using:

    python pwb.py pșnbot.py
"""
import os
import re
import datetime
from enum import Enum
from pytz import timezone
from typing import Generator

import pywikibot
from pywikibot import pagegenerators, textlib
from pywikibot.bot import SingleSiteBot

months = ['ianuarie', 'februarie', 'martie', 'aprilie', 'mai', 'iunie', 'iulie',
	'august', 'septembrie', 'octombrie', 'noiembrie', 'decembrie']

ARCHIVE_SECTIONS = [
	'Pagini șterse',
	'Pagini șterse rapid',
	'Pagini redirecționate',
	'Pagini unite',
	'Pagini păstrate',
	'Pagini păstrate rapid',
]
ARCHIVE_FOOTER = '{{Pagini de șters/Arhiva discuțiilor}}'
RESULT_SECTIONS = [
	('stergere rapida', 'Pagini șterse rapid'),
	('stergere', 'Pagini șterse'),
	('redirectionare', 'Pagini redirecționate'),
	('unire', 'Pagini unite'),
	('pastrare rapida', 'Pagini păstrate rapid'),
	('pastrare', 'Pagini păstrate'),
]

_DIACRITICS = str.maketrans({
	'ă': 'a', 'â': 'a', 'î': 'i', 'ș': 's', 'ş': 's', 'ț': 't', 'ţ': 't',
	'Ă': 'a', 'Â': 'a', 'Î': 'i', 'Ș': 's', 'Ş': 's', 'Ț': 't', 'Ţ': 't',
})

def normalize_text(text):
	text = text.translate(_DIACRITICS).lower()
	return re.sub(r'\s+', ' ', text).strip()

def month_name(month):
	return months[month-1]

def parse_start_date(value):
	if not value:
		return None
	match = re.search(r'(\d{1,2})\s+([^\s,]+)\s+(\d{4})', normalize_text(value))
	if not match:
		return None
	month_token = match.group(2)
	for index, name in enumerate(months, start=1):
		if month_token == normalize_text(name):
			return int(match.group(3)), index
	return None

def section_for_result(result):
	normalized = normalize_text(result)
	for prefix, section in RESULT_SECTIONS:
		if normalized.startswith(prefix):
			return section
	return None

def next_month(month):
	return (month % 12) + 1

def next_year(year, month):
	if month == 12:
		return year + 1
	return year

class ProcessType(Enum):
	ALL = 1
	ONE = 3


class PSNBot(SingleSiteBot):
	def __init__(self, month, year, generator: Generator, processor: ProcessType):
		super(PSNBot, self).__init__(
	            generator=generator, site=pywikibot.Site())
		self.month = month
		self.year = year
		self.generator = generator
		self.psp = "Wikipedia:Pagini de șters"
		self.counter['proposed'] = 0
		if processor == ProcessType.ONE:
			self.limit = 1
		else:
			self.limit = None

	"""Returns the username of the initial author of the page"""
	def get_initial_author(self, page):
		return page.oldest_revision.user

	def get_tagger(self, page):
		starttime = pywikibot.Timestamp.fromtimestampformat("%04d%02d%02d" % (next_year(self.year, self.month), next_month(self.month), 1))
		endtime   = pywikibot.Timestamp.fromtimestampformat("%04d%02d%02d" % (self.year, self.month, 1))
		tz = timezone("Europe/Bucharest")
		starttime -= tz.localize(starttime).utcoffset()
		endtime -= tz.localize(endtime).utcoffset()
		#print(starttime, endtime)
		revs = []
		for rev in page.revisions(content=True, starttime=starttime, endtime=endtime):
			if rev.text and rev.text.find("{{notabilitate") == -1 and \
				rev.text.find("notabilitate=") == -1 and \
				rev.text.find("notabilitate =") == -1 and \
				rev.text.find("{{Notabilitate") == -1:
				continue
			#print(rev, "\n")
			revs.append(rev)

		lastrev = revs[-1] # the last revision is the first one chronologically

		if not lastrev:
			raise Exception(f"Could not find tagger for page {page.title()}")

		#print(lastrev)
		return lastrev.user

	def get_proposal_page(self, page):
		ps_title = ps_title_base = self.psp + "/" + page.title()
		index = 1
		p = pywikibot.Page(self.site, ps_title)
		while p.exists():
			index += 1
			ps_title = ps_title_base + " (" + str(index) + ")"
			p = pywikibot.Page(self._site, ps_title)
		return p, ps_title[ps_title.rfind("/")+1:]

	def deletion_proposed(self, page):
		text = page.get()
		if text.find("{{șterge") > -1:
			return True
		return False

	def prepare_psn(self, tagger):
		return "{{subst:pșn|user=%s|lună=%s|an=%d}}" % (tagger, month_name(self.month), self.year)

	def update_article(self, page, ps_title, tagger):
		text = "{{șterge|1=%s|discuție=%s}}" % (self.prepare_psn(tagger), ps_title)
		page.text = text + page.text
		page.save("Nominalizez pentru ștergere din cauza posibilei lipse de notabilitate")
		
	def create_nomination(self, page, ps_page, ps_title, tagger):
		text = "{{subst:formular ștergere|%s|%s|3=%s}}--Mesaj livrat de un [[Utilizator:PȘNBot|robot]]. ~~~~~" % (page.title(), ps_title, self.prepare_psn(tagger))
		ps_page.text = text
		ps_page.save("Creez o propunere nouă de ștergere")

	def update_list(self, ps_page):
		proposal_section = "== Discuții curente =="
		list_page = pywikibot.Page(self._site, self.psp)
		list_page.text = list_page.text.replace(proposal_section, proposal_section + "\n{{" + ps_page.title() + "}}")
		list_page.save("Adaug o propunere nouă de ștergere")

	def get_closed_summary(self, text):
		"""Return the parameters of a closed deletion discussion, if any."""
		if 'rezumat' not in normalize_text(text):
			return None
		try:
			templates = textlib.extract_templates_and_params(text)
		except Exception:
			pywikibot.exception("Could not parse templates")
			return None
		for name, params in templates:
			name = normalize_text(name.replace('_', ' '))
			if name.startswith('format:'):
				name = name[len('format:'):].strip()
			if name != 'rezumat propunere de stergere':
				continue
			normalized = {}
			for key, value in params.items():
				if value:
					normalized[normalize_text(key.replace('_', ' '))] = value.strip()
			if normalized.get('rezultat'):
				return normalized
		return None

	def get_archive_title(self, year, month):
		return "%s/Arhiva discuțiilor/%d/%s" % (
			self.psp, year, month_name(month).capitalize())

	def create_archive_text(self):
		sections = ["== %s ==" % section for section in ARCHIVE_SECTIONS]
		return "\n\n".join(sections) + "\n\n" + ARCHIVE_FOOTER + "\n"

	def is_archive_heading(self, line, heading):
		match = re.match(r'^\s*==\s*(.*?)\s*==\s*$', line)
		return match is not None and normalize_text(match.group(1)) == normalize_text(heading)

	def ensure_archive_sections(self, lines):
		missing = [section for section in ARCHIVE_SECTIONS
			if not any(self.is_archive_heading(line, section) for line in lines)]
		if not missing:
			return lines

		footer_index = None
		for index, line in enumerate(lines):
			if ARCHIVE_FOOTER in line:
				footer_index = index
				break

		block = []
		for section in missing:
			block.extend(["== %s ==" % section, ""])

		if footer_index is None:
			if lines and lines[-1].strip():
				lines.append("")
			lines.extend(block)
			lines.append(ARCHIVE_FOOTER)
		else:
			if footer_index > 0 and lines[footer_index - 1].strip():
				block.insert(0, "")
			lines[footer_index:footer_index] = block
		return lines

	def insert_archive_entry(self, lines, section, title):
		start_index = None
		for index, line in enumerate(lines):
			if self.is_archive_heading(line, section):
				start_index = index
				break
		if start_index is None:
			return lines

		end_index = len(lines)
		for index in range(start_index + 1, len(lines)):
			if re.match(r'^\s*==[^=]', lines[index]) or ARCHIVE_FOOTER in lines[index]:
				end_index = index
				break

		insert_index = start_index + 1
		for index in range(start_index + 1, end_index):
			if lines[index].strip():
				insert_index = index + 1
		lines.insert(insert_index, "* [[%s]]" % title)
		return lines

	def update_archive_page(self, archive_title, entries):
		archive_page = pywikibot.Page(self._site, archive_title)
		text = archive_page.text
		if text.strip():
			lines = self.ensure_archive_sections(text.splitlines())
		else:
			lines = self.create_archive_text().splitlines()

		changed = False
		for section, titles in entries.items():
			for title in titles:
				link = "[[%s]]" % title
				if any(link in line for line in lines):
					continue
				lines = self.insert_archive_entry(lines, section, title)
				changed = True

		if not changed:
			return True

		archive_page.text = "\n".join(lines) + "\n"
		try:
			archive_page.save("Arhivez discuțiile de ștergere încheiate")
		except Exception:
			pywikibot.exception("Could not save archive page %s" % archive_title)
			return False
		pywikibot.output("Archived discussions on %s" % archive_title)
		return True

	def remove_from_list(self, titles):
		list_page = pywikibot.Page(self._site, self.psp)
		text = list_page.text
		new_text = text
		for title in titles:
			escaped_title = r'[ _]+'.join(re.escape(part) for part in title.split(' '))
			pattern = (r'(?im)^[ \t]*\{\{[ \t]*'
				+ escaped_title
				+ r'[ \t]*\}\}[ \t]*(?:\r?\n|$)')
			new_text = re.sub(pattern, '', new_text)
		if new_text == text:
			return
		list_page.text = new_text
		try:
			list_page.save("Elimin discuțiile de ștergere arhivate")
		except Exception:
			pywikibot.exception("Could not update %s" % self.psp)

	def archive_closed_discussions(self):
		list_page = pywikibot.Page(self._site, self.psp)
		discussion_pages = sorted(
			(page for page in list_page.templates()
				if page.title().startswith(self.psp + "/")
				and not page.title().startswith(self.psp + "/Arhiva discuțiilor")),
			key=lambda page: page.title())
		if not discussion_pages:
			pywikibot.output("No current deletion discussions found.")
			return

		batches = {}
		for page in self.site.preloadpages(discussion_pages, content=True):
			params = self.get_closed_summary(page.text)
			if params is None:
				continue
			section = section_for_result(params['rezultat'])
			if section is None:
				pywikibot.warning("Unknown deletion result %r on %s" % (
					params['rezultat'], page.title()))
				continue
			start = parse_start_date(params.get('start'))
			if start is None:
				pywikibot.warning("Could not parse start date on %s" % page.title())
				continue

			year, month = start
			archive_title = self.get_archive_title(year, month)
			entries = batches.setdefault(archive_title, {})
			entries.setdefault(section, []).append(page.title(with_section=False))

		archived_titles = []
		for archive_title, entries in batches.items():
			if self.update_archive_page(archive_title, entries):
				for titles in entries.values():
					archived_titles.extend(titles)

		if archived_titles:
			self.remove_from_list(archived_titles)
		else:
			pywikibot.output("No closed deletion discussions to archive.")

	def notify_creator(self, page, ps_title, tagger, author):
		author_page = pywikibot.Page(self._site, "Discuție Utilizator:" + author)
		if author_page.exists():
			text = author_page.text
		else:
			text = ""

		this_month = datetime.datetime.now().month
		this_year = datetime.datetime.now().year
		diff = (this_year - self.year) * 12 + (this_month - self.month)
		if diff <= 0:
			raise ValueError("Invalid month provided")
		author_page.text = text + "\n{{subst:au-pșn|%s|%s|luni=%d|nominator=%s}}--Mesaj livrat de un [[Utilizator:PȘNBot|robot]]. ~~~~~" % (page.title(), ps_title, diff, tagger)
		author_page.save("Pagină nominalizată pentru ștergere")

	def treat(self, page):
		print(page.title())
		if self.deletion_proposed(page):
			return False

		if self.limit is not None and self.counter['proposed'] >= self.limit:
			return False

		ps_page, ps_title = self.get_proposal_page(page)
		tagger = self.get_tagger(page)
		author = self.get_initial_author(page)

		answer = True
		print(ps_page.title(), tagger, author)
		#answer = pywikibot.input_yn("Nominate for deletion %s?" % page.title())
		if answer:
			self.create_nomination(page, ps_page, ps_title, tagger)
			self.update_list(ps_page)
			self.update_article(page, ps_title, tagger)
			self.notify_creator(page, ps_title, tagger, author)
			self.counter['proposed'] += 1

def main():
	month_diff = 4

	processor = ProcessType.ALL
	for arg in pywikibot.handle_args():
		if arg.startswith("-all"):
			processor = ProcessType.ALL
		if arg.startswith("-one"):
			processor = ProcessType.ONE
		if arg.startswith("-months:"):
			month_diff = int(arg[len("-months:"):])

	year = datetime.datetime.now().year
	month = datetime.datetime.now().month
	if month <= month_diff:
		year -= 1
	month = (month - 1 + 12 - month_diff) % 12

	pywikibot.Site().login()
	cat = pywikibot.Category(pywikibot.Site(), u"Categorie:Articole despre subiecte cu notabilitate incertă din %s %d" % (months[month],year))
	generator = pagegenerators.CategorizedPageGenerator(cat)
	#page = pywikibot.Page(pywikibot.Site(), "Metropola TV")
	bot = PSNBot(month+1, year, generator, processor)
	#bot.get_tagger(page)
	bot.run()
	bot.archive_closed_discussions()
	
if __name__ == "__main__":
	main()
